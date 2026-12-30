#ifndef FADCAST_INTERNAL_SCREEN_H
#define FADCAST_INTERNAL_SCREEN_H
#include <stddef.h>
#include <stdint.h>
uint32_t FCScreenABI(void);
uint64_t FCScreenReserve(void *, size_t);
int32_t FCScreenOp(uint64_t, uint32_t, void *, size_t, void *, size_t);
int FCScreenPush(uint64_t, int64_t, void *, size_t);
void FCScreenClose(uint64_t);
#endif
