package main

import (
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestLinuxResources(t *testing.T) {
	dir := t.TempDir()
	write := func(name, value string) {
		t.Helper()
		path := filepath.Join(dir, name)
		if err := os.MkdirAll(filepath.Dir(path), 0700); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(path, []byte(value), 0600); err != nil {
			t.Fatal(err)
		}
	}
	write("stat", "cpu  10 5 5 25 5 0 0 0 7 0\ncpu0  10 5 5 25 5\n")
	write("meminfo", "MemTotal:       2048 kB\nMemFree: 12 kB\nMemAvailable:  512 kB\n")
	cpu, mem := linuxResources(dir, dir)
	if cpu.scope != "host" || cpu.total != 50 || cpu.busy != 20 || mem == nil || mem.Scope != "host" || mem.Used != 1536<<10 || mem.Total != 2<<20 {
		t.Fatalf("host %+v %+v", cpu, mem)
	}
	write("self/cgroup", "0::/tenant\n")
	write("tenant/cpu.max", "50000 100000")
	write("tenant/cpu.stat", "usage_usec 1250000\nuser_usec 1000000")
	write("tenant/memory.max", "1048576")
	write("tenant/memory.current", "800000")
	write("tenant/memory.stat", "active_file 1200\ninactive_file 200000\n")
	c, m := linuxResources(dir, dir)
	if c.scope != "cgroup" || c.cores != .5 || c.busy != 1.25 || m == nil || m.Scope != "cgroup" || m.Used != 600000 || m.Total != 1<<20 {
		t.Fatalf("limited container %+v %+v", c, m)
	}
	now := time.Now()
	c.at = now
	next := c
	next.at = now.Add(5 * time.Second)
	next.busy += 1
	if v := next.percent(c); v == nil || *v != 40 {
		t.Fatal("fractional core utilization")
	}
	write("tenant/cpu.max", "max 100000")
	write("tenant/memory.max", "max")
	c, m = linuxResources(dir, dir)
	if c != cpu || m == nil || *m != *mem {
		t.Fatal("unlimited cgroup must use host")
	}
	write("stat", "cpu 1 4 broken 5")
	write("meminfo", "MemTotal: 42 kB")
	c, m = linuxResources(dir, dir)
	if c.scope != "" || m != nil {
		t.Fatal("invalid readings must be missing")
	}
}
