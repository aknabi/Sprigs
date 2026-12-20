package registry

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"slices"
	"strings"
	"sync"
)

// ZoneFile is the local DNS provider for rehearsals: a private JSON file of
// A/AAAA record sets for one zone. It is also the controlled resolver that
// work uses to confirm publication. It accepts only direct children of its
// zone with valid labels, and every write is read back before it returns, so a
// successful call is a confirmed one. It holds no provider credentials.
type ZoneFile struct {
	mu   sync.Mutex
	path string
	zone string
}

type zoneData struct {
	Zone    string              `json:"zone"`
	Records map[string][]string `json:"records"`
}

var errNoRecord = errors.New("registry: no such record in the zone")

// OpenZoneFile opens or creates the zone file for zone.
func OpenZoneFile(path, zone string) (*ZoneFile, error) {
	if !validZone(zone) {
		return nil, ErrConfig
	}
	z := &ZoneFile{path: path, zone: zone}
	if _, err := os.Lstat(path); errors.Is(err, os.ErrNotExist) {
		if err = z.write(zoneData{Zone: zone, Records: map[string][]string{}}); err != nil {
			return nil, err
		}
	}
	if _, err := z.read(); err != nil {
		return nil, err
	}
	return z, nil
}

func (z *ZoneFile) read() (zoneData, error) {
	data, err := os.ReadFile(z.path)
	if err != nil {
		return zoneData{}, err
	}
	var d zoneData
	if err = strictJSON(data, &d); err != nil {
		return zoneData{}, err
	}
	if d.Zone != z.zone || d.Records == nil {
		return zoneData{}, fmt.Errorf("registry: zone file is not for %s", z.zone)
	}
	return d, nil
}

func (z *ZoneFile) write(d zoneData) error {
	return writePrivate(z.path, func(f *os.File) error { return json.NewEncoder(f).Encode(d) })
}

// child checks that name is one valid label directly under the zone.
func (z *ZoneFile) child(name string) error {
	label, ok := strings.CutSuffix(name, "."+z.zone)
	if l, err := Canonical(label); !ok || err != nil || l != label {
		return fmt.Errorf("registry: %q is outside the managed zone", name)
	}
	return nil
}

func (z *ZoneFile) change(ctx context.Context, name string, addrs []string) error {
	if err := z.child(name); err != nil {
		return err
	}
	if err := ctx.Err(); err != nil {
		return err
	}
	z.mu.Lock()
	defer z.mu.Unlock()
	d, err := z.read()
	if err != nil {
		return err
	}
	if addrs == nil {
		delete(d.Records, name)
	} else {
		d.Records[name] = addrs
	}
	if err = z.write(d); err != nil {
		return err
	}
	check, err := z.read()
	if err != nil {
		return err
	}
	if !slices.Equal(check.Records[name], addrs) {
		return errors.New("registry: zone change was not confirmed")
	}
	return nil
}

func (z *ZoneFile) Upsert(ctx context.Context, name string, addrs []string) error {
	canon, err := CanonicalAddresses(addrs)
	if err != nil {
		return err
	}
	return z.change(ctx, name, canon)
}

func (z *ZoneFile) Delete(ctx context.Context, name string) error {
	return z.change(ctx, name, nil)
}

func (z *ZoneFile) List(ctx context.Context) (map[string][]string, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	z.mu.Lock()
	defer z.mu.Unlock()
	d, err := z.read()
	return d.Records, err
}

func (z *ZoneFile) Resolve(ctx context.Context, host string) ([]string, error) {
	if err := z.child(host); err != nil {
		return nil, err
	}
	records, err := z.List(ctx)
	if err != nil {
		return nil, err
	}
	if addrs, ok := records[host]; ok {
		return slices.Clone(addrs), nil
	}
	return nil, errNoRecord
}
