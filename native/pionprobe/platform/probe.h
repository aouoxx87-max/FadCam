#ifndef FADCAST_PROBE_H
#define FADCAST_PROBE_H
#include <stdint.h>
#include <stddef.h>
#ifdef __cplusplus
extern "C" {
#endif
uint32_t FCProbeABI(void);
uint64_t FCProbeReserve(void *config,size_t size);
int32_t FCProbeOp(uint64_t handle,uint32_t op,void *input,size_t input_size,void *output,size_t output_capacity);
void FCProbeClose(uint64_t handle);
enum FCProbeOperation { FC_LOCAL_PORT=1, FC_PEER_PORT, FC_LOCAL_SDP, FC_PEER_SDP, FC_LOCAL_BIND, FC_PEER_BIND, FC_LOCAL_READY, FC_PEER_READY, FC_SEND_BARS, FC_RECEIVE_AU, FC_COUNTERS };
#ifdef __cplusplus
}
#endif
#endif
