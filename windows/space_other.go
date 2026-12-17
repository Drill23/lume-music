//go:build !windows

package main

func linkHasSpace(dir string) bool { return false }
