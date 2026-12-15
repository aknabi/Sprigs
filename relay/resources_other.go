//go:build !linux

package main

// Non-Linux builds use the explicitly labelled process and Go memory readings.
func systemResources() (cpuCounters, *spaceUsage) { return cpuCounters{}, nil }
