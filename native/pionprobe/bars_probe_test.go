//go:build !fadcast_internal

package main

import "testing"

func TestBundledAUsHaveConfigurationAndIDR(t *testing.T) {
	for i := 0; i < 16; i++ {
		if !independentAU(fixtureAU(i)) {
			t.Fatalf("fixture %d not independently decodable", i)
		}
	}
}
