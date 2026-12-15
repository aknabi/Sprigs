package main

import (
	"math"
	"runtime"
	"runtime/metrics"
	"sync/atomic"
	"syscall"
	"time"
)

// The sampler owns the deltas. Operators only read immutable snapshots, so
// opening the console never triggers a filesystem query under the spool lock.
type resourceMonitor struct {
	latest    atomic.Pointer[resourceSample]
	previous  cpuCounters
	busySince time.Time
}

type resourceSample struct {
	At       int64       `json:"at"`
	CPU      *float64    `json:"cpuPercent,omitempty"`
	CPUScope string      `json:"cpuScope"`
	Cores    float64     `json:"cores,omitempty"`
	Busy     bool        `json:"sustainedCPU"`
	Memory   *spaceUsage `json:"memory,omitempty"`
	Disk     *spaceUsage `json:"disk,omitempty"`
}

type spaceUsage struct {
	Scope string `json:"scope"`
	Used  uint64 `json:"used"`
	Total uint64 `json:"total,omitempty"`
}

// Host counters are in ticks. Limited groups and the process fallback use
// seconds of CPU time divided by elapsed time and the available core count.
type cpuCounters struct {
	scope              string
	busy, total, cores float64
	at                 time.Time
}

func (c cpuCounters) percent(old cpuCounters) *float64 {
	if c.scope == "" || c.scope != old.scope || c.cores != old.cores || c.busy < old.busy {
		return nil
	}
	total := c.total - old.total
	if c.cores > 0 {
		total = c.at.Sub(old.at).Seconds() * c.cores
	}
	if total <= 0 {
		return nil
	}
	value := math.Min(100, 100*(c.busy-old.busy)/total)
	return &value
}

func (m *resourceMonitor) sample(dir string) {
	cpu, memory := systemResources()
	if cpu.scope == "" {
		cpu = processCPU()
	}
	if memory == nil {
		memory = runtimeMemory()
	}
	cpu.at = time.Now()
	m.publish(cpu, memory, dataVolume(dir))
}

func (m *resourceMonitor) publish(cpu cpuCounters, memory, disk *spaceUsage) {
	value := cpu.percent(m.previous)
	if value == nil || *value < 85 || cpu.at.Sub(m.previous.at) > 15*time.Second {
		m.busySince = time.Time{}
	} else if m.busySince.IsZero() {
		m.busySince = m.previous.at
	}
	m.previous = cpu
	m.latest.Store(&resourceSample{
		At: cpu.at.Unix(), CPU: value, CPUScope: cpu.scope, Cores: cpu.cores,
		Busy:   !m.busySince.IsZero() && cpu.at.Sub(m.busySince) >= time.Minute,
		Memory: memory, Disk: disk,
	})
}

func processCPU() cpuCounters {
	var r syscall.Rusage
	if syscall.Getrusage(syscall.RUSAGE_SELF, &r) != nil {
		return cpuCounters{}
	}
	seconds := float64(r.Utime.Nano()+r.Stime.Nano()) / 1e9
	return cpuCounters{scope: "process", busy: seconds, cores: float64(runtime.NumCPU())}
}

func runtimeMemory() *spaceUsage {
	s := []metrics.Sample{{Name: "/memory/classes/total:bytes"}, {Name: "/memory/classes/heap/released:bytes"}}
	metrics.Read(s)
	if s[0].Value.Kind() != metrics.KindUint64 || s[1].Value.Kind() != metrics.KindUint64 {
		return nil
	}
	total, released := s[0].Value.Uint64(), s[1].Value.Uint64()
	return &spaceUsage{Scope: "runtime", Used: total - min(total, released)}
}

func dataVolume(dir string) *spaceUsage {
	var fs syscall.Statfs_t
	if syscall.Statfs(dir, &fs) != nil || fs.Bsize <= 0 || fs.Blocks == 0 || fs.Bfree > fs.Blocks {
		return nil
	}
	// Count only free space available to the relay, excluding reserved blocks.
	used := fs.Blocks - fs.Bfree
	available := fs.Bavail
	if available > fs.Bfree {
		available = 0 // some filesystems report negative availability as unsigned
	}
	if used+available == 0 || fs.Blocks > math.MaxUint64/uint64(fs.Bsize) {
		return nil
	}
	return &spaceUsage{Scope: "volume", Used: used * uint64(fs.Bsize), Total: (used + available) * uint64(fs.Bsize)}
}
