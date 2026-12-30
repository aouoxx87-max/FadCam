//go:build fadcast_policytest && !android

// Host-only negative socket adapter for parser/proof unit tests. It cannot open a socket.
// Android always links the real Network + ifindex implementation instead.
#include "../fadcast/lan_socket.h"
int probe_direct(struct fc_link *l) { return 0; }
int probe_iface(int fd,unsigned index,char *name,int size,int *mtu,unsigned *flags) { return 0; }
int probe_reserve(struct fc_link *l,unsigned short *port) { return -1; }
int probe_connect(struct fc_link *l,int fd,unsigned short port) { return 0; }
