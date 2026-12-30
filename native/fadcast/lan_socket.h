// BSD-3-Clause. Private to the confined transport, not a general dial API.
#pragma once
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
// IPv4 fields are in network order. Android net_handle is the selected Wi-Fi
// Network's handle, or 0 only for an OS-identified Wi-Fi tethering interface.
struct fc_link {
  uint32_t source, peer;
  unsigned ifindex;
  int prefix;
  uint64_t net_handle;
};
int fc_bind_udp(const struct fc_link *link);
#ifdef __cplusplus
}
#endif
