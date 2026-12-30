//go:build !fadcast_internal

package main

/*
#include <stdint.h>
#include <stddef.h>
*/
import "C"
import "unsafe"

//export FCProbeABI
func FCProbeABI() C.uint32_t { return 0x46435001 }

//export FCProbeReserve
func FCProbeReserve(config unsafe.Pointer, n C.size_t) C.uint64_t {
	return reserveABI(config, n, false)
}

//export FCProbeOp
func FCProbeOp(id C.uint64_t, op C.uint32_t, input unsafe.Pointer, n C.size_t, out unsafe.Pointer, cap C.size_t) C.int32_t {
	return opABI(id, op, input, n, out, cap, false)
}

//export FCProbeClose
func FCProbeClose(id C.uint64_t) { closeABI(id, false) }
