package main

import "golang.org/x/sys/windows"

func linkHasSpace(dir string) bool {
	path, err := windows.UTF16PtrFromString(dir)
	if err != nil {
		return false
	}
	var free uint64
	return windows.GetDiskFreeSpaceEx(path, &free, nil, nil) == nil && free > 1024*1024*1024
}
