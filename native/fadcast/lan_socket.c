#include "lan_socket.h"
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <ifaddrs.h>
#include <net/if.h>
#include <sys/socket.h>
#include <unistd.h>
#include <android/multinetwork.h>

static int private4(uint32_t n) {
  return n >> 24 == 10 || n >> 20 == 0xac1 || n >> 16 == 0xc0a8;
}
static int has_local_address(const struct fc_link *l) {
  struct ifaddrs *list;
  int matches = 0;
  if (!l || !l->ifindex || l->prefix < 1 || l->prefix > 30)
    return 0;
  uint32_t a = ntohl(l->source), b = ntohl(l->peer),
           host = UINT32_MAX >> l->prefix;
  if (!private4(a) || !private4(b) || a == b || ((a ^ b) & ~host) ||
      !(a & host) || !(b & host) || (a & host) == host || (b & host) == host)
    return 0;
  if (getifaddrs(&list) != 0)
    return 0;
  for (struct ifaddrs *i = list; i; i = i->ifa_next) {
    if (!i->ifa_addr || !i->ifa_netmask || i->ifa_addr->sa_family != AF_INET ||
        !(i->ifa_flags & IFF_UP) ||
        (i->ifa_flags & (IFF_LOOPBACK | IFF_POINTOPOINT)))
      continue;
    if (((struct sockaddr_in *)i->ifa_addr)->sin_addr.s_addr != l->source)
      continue;
    if (if_nametoindex(i->ifa_name) != l->ifindex ||
        ntohl(((struct sockaddr_in *)i->ifa_netmask)->sin_addr.s_addr) !=
            ~host) {
      matches = 0;
      break;
    }
    matches++;
  }
  freeifaddrs(list);
  return matches == 1;
}
int fc_bind_udp(const struct fc_link *l) {
  if (!has_local_address(l)) {
    errno = EADDRNOTAVAIL;
    return -1;
  }
  int fd = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
  if (fd < 0)
    return -1;
  const int one = 1;
  int flags = fcntl(fd, F_GETFD);
  if (flags < 0 || fcntl(fd, F_SETFD, flags | FD_CLOEXEC) < 0)
    goto fail;
  if (setsockopt(fd, SOL_SOCKET, SO_DONTROUTE, &one, sizeof(one)) != 0)
    goto fail;
  if (l->net_handle && android_setsocknetwork(l->net_handle, fd) != 0)
    goto fail;
  // Linux UAPI SO_BINDTOIFINDEX = 62. An old kernel / SELinux denial is
  // terminal.
  if (setsockopt(fd, SOL_SOCKET, 62, &l->ifindex, sizeof(l->ifindex)) != 0)
    goto fail;
  struct sockaddr_in local = {0};
  local.sin_family = AF_INET;
  local.sin_addr.s_addr = l->source;
  if (bind(fd, (struct sockaddr *)&local, sizeof(local)) != 0)
    goto fail;
  return fd;
fail: {
  int saved = errno;
  close(fd);
  errno = saved;
  return -1;
}
}
