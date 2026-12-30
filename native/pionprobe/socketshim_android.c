// Reuse the locked native per-socket bind, not a Go wildcard listener.
#define fc_bind_udp fc_probe_bind_udp
#include "../fadcast/lan_socket.c"
#include <string.h>
int probe_direct(struct fc_link *l){
 if(!has_local_address(l))return 0;
 // Android: user-selected Network/tether proof from the authenticated control plane;
 // SO_DONTROUTE + SO_BINDTOIFINDEX are mandatory inside fc_bind_udp.
 return 1;
}
int probe_reserve(struct fc_link *l, unsigned short *port){
 if(!probe_direct(l))return -1;int fd=fc_bind_udp(l);if(fd<0)return -1;
 struct sockaddr_in a={0};socklen_t len=sizeof(a);if(getsockname(fd,(struct sockaddr*)&a,&len)!=0||a.sin_addr.s_addr!=l->source||!a.sin_port){close(fd);return -1;}*port=ntohs(a.sin_port);return fd;
}
int probe_connect(struct fc_link*l,int fd,unsigned short port){struct sockaddr_in peer={0};peer.sin_family=AF_INET;peer.sin_addr.s_addr=l->peer;peer.sin_port=htons(port);
 return port && probe_direct(l) && connect(fd,(struct sockaddr*)&peer,sizeof(peer))==0;
}

// Use the selected UDP fd for interface metadata, not Go’s Android RTM_GETLINK enumerator.
#include <sys/ioctl.h>
int probe_iface(int fd,unsigned index,char *name,int size,int *mtu,unsigned *flags){
 if(size<IF_NAMESIZE || !if_indextoname(index,name)) return 0;
 struct ifreq r={0};memcpy(r.ifr_name,name,IF_NAMESIZE);
 if(ioctl(fd,SIOCGIFMTU,&r)<0||r.ifr_mtu<576)return 0;*mtu=r.ifr_mtu;
 if(ioctl(fd,SIOCGIFFLAGS,&r)<0)return 0;
 unsigned f=(unsigned short)r.ifr_flags;if(!(f&IFF_UP)||(f&(IFF_LOOPBACK|IFF_POINTOPOINT)))return 0;
 *flags=(f&IFF_BROADCAST?1u:0u)|(f&IFF_MULTICAST?2u:0u)|(f&IFF_RUNNING?4u:0u);return 1;
}
