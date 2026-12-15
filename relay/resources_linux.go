package main

import (
	"os"
	"path/filepath"
	"strconv"
	"strings"
)

// Linux host totals work on a Droplet. In a limited Docker container the
// host can be much larger, so prefer the current cgroup v2 limits per resource.
func systemResources() (cpuCounters, *spaceUsage) {
	return linuxResources("/proc", "/sys/fs/cgroup")
}

func linuxResources(proc, groups string) (cpuCounters, *spaceUsage) {
	cpu := hostCPU(readStat(proc, "stat"))
	mem := hostMemory(readStat(proc, "meminfo"))
	for _, line := range strings.Split(readStat(proc, "self/cgroup"), "\n") {
		path, ok := strings.CutPrefix(line, "0::/")
		if !ok || (path != "" && !filepath.IsLocal(path)) {
			continue
		}
		dir := filepath.Join(groups, path)
		fields := strings.Fields(readStat(dir, "cpu.max"))
		if len(fields) == 2 {
			quota, _ := strconv.ParseUint(fields[0], 10, 64)
			period, _ := strconv.ParseUint(fields[1], 10, 64)
			usec, ok := statValue(readStat(dir, "cpu.stat"), "usage_usec")
			if ok && quota > 0 && period > 0 {
				cpu = cpuCounters{scope: "cgroup", busy: float64(usec) / 1e6, cores: float64(quota) / float64(period)}
			}
		}
		limit, err := strconv.ParseUint(readStat(dir, "memory.max"), 10, 64)
		if err == nil && limit > 0 && (mem == nil || limit <= mem.Total) {
			current, err := strconv.ParseUint(readStat(dir, "memory.current"), 10, 64)
			if err == nil {
				cache, _ := statValue(readStat(dir, "memory.stat"), "inactive_file")
				mem = &spaceUsage{Scope: "cgroup", Used: current - min(cache, current), Total: limit}
			}
		}
		break
	}
	return cpu, mem
}

func readStat(dir, name string) string {
	b, _ := os.ReadFile(filepath.Join(dir, name))
	return strings.TrimSpace(string(b))
}

func statValue(data, key string) (uint64, bool) {
	for line := range strings.SplitSeq(data, "\n") {
		if strings.HasPrefix(line, key+" ") {
			fields := strings.Fields(line)
			if len(fields) >= 2 {
				n, err := strconv.ParseUint(fields[1], 10, 64)
				return n, err == nil
			}
		}
	}
	return 0, false
}

func hostMemory(data string) *spaceUsage {
	total, ok := statValue(data, "MemTotal:")
	free, valid := statValue(data, "MemAvailable:")
	if !ok || !valid || total == 0 || free > total {
		return nil
	}
	return &spaceUsage{Scope: "host", Used: (total - free) * 1024, Total: total * 1024}
}

func hostCPU(data string) cpuCounters {
	line, _, _ := strings.Cut(data, "\n")
	fields := strings.Fields(line)
	if len(fields) < 5 || fields[0] != "cpu" {
		return cpuCounters{}
	}
	// Guest time is already included in user and nice. Treat I/O wait as idle.
	cpu := cpuCounters{scope: "host"}
	for i, s := range fields[1:min(9, len(fields))] {
		n, err := strconv.ParseUint(s, 10, 64)
		if err != nil {
			return cpuCounters{}
		}
		cpu.total += float64(n)
		if i != 3 && i != 4 {
			cpu.busy += float64(n)
		}
	}
	return cpu
}
