#include "passerelle.h"
#include <arpa/inet.h>
#include <net/if.h>
#include <netinet/in.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/sysctl.h>
#include <sys/types.h>

// <net/route.h> n'est pas dans le SDK iOS : mêmes structures que celles de macOS (noyau commun).
#define P_RTF_GATEWAY 0x2
#define P_RTA_DST 0x1
#define P_RTA_GATEWAY 0x2
#define P_RTAX_MAX 8
#define P_NET_RT_FLAGS 2

struct p_rt_metrics {
    uint32_t rmx_locks, rmx_mtu, rmx_hopcount;
    int32_t rmx_expire;
    uint32_t rmx_recvpipe, rmx_sendpipe, rmx_ssthresh, rmx_rtt, rmx_rttvar, rmx_pksent, rmx_state;
    uint32_t rmx_filler[3];
};
struct p_rt_msghdr {
    unsigned short rtm_msglen;
    unsigned char rtm_version, rtm_type;
    unsigned short rtm_index;
    int rtm_flags, rtm_addrs;
    pid_t rtm_pid;
    int rtm_seq, rtm_errno, rtm_use;
    uint32_t rtm_inits;
    struct p_rt_metrics rtm_rmx;
};

#define P_ARRONDI(n) ((n) > 0 ? (1 + (((n) - 1) | (sizeof(uint32_t) - 1))) : sizeof(uint32_t))

int passerelle_wifi(const char *interface, char *sortie, size_t taille) {
    if (!interface || !sortie || taille < INET_ADDRSTRLEN) return 0;
    unsigned int index = if_nametoindex(interface);
    if (index == 0) return 0;

    int mib[6] = {CTL_NET, PF_ROUTE, 0, AF_INET, P_NET_RT_FLAGS, P_RTF_GATEWAY};
    size_t longueur = 0;
    if (sysctl(mib, 6, NULL, &longueur, NULL, 0) < 0 || longueur == 0) return 0;
    longueur += longueur / 4;                       // marge : la table peut grossir entre les deux appels
    char *tampon = malloc(longueur);
    if (!tampon) return 0;
    if (sysctl(mib, 6, tampon, &longueur, NULL, 0) < 0) { free(tampon); return 0; }

    int trouve = 0;
    for (char *p = tampon; p + sizeof(struct p_rt_msghdr) <= tampon + longueur;) {
        struct p_rt_msghdr *m = (struct p_rt_msghdr *)p;
        if (m->rtm_msglen < sizeof(struct p_rt_msghdr) || p + m->rtm_msglen > tampon + longueur) break;
        if (m->rtm_index == index && (m->rtm_addrs & P_RTA_DST) && (m->rtm_addrs & P_RTA_GATEWAY)) {
            char *a = (char *)(m + 1), *fin = p + m->rtm_msglen;
            struct sockaddr *dst = NULL, *pas = NULL;
            for (int i = 0; i < P_RTAX_MAX && a + 2 <= fin; i++) {
                if (!(m->rtm_addrs & (1 << i))) continue;
                struct sockaddr *sa = (struct sockaddr *)a;
                if (i == 0) dst = sa;
                if (i == 1) pas = sa;
                a += P_ARRONDI(sa->sa_len);
            }
            // Route par défaut (destination 0.0.0.0) de cette interface, passerelle IPv4.
            if (dst && pas && pas->sa_family == AF_INET && pas->sa_len >= sizeof(struct sockaddr_in)
                && (dst->sa_len < 8 || ((struct sockaddr_in *)dst)->sin_addr.s_addr == 0)) {
                struct in_addr ad = ((struct sockaddr_in *)pas)->sin_addr;
                if (ad.s_addr != 0 && inet_ntop(AF_INET, &ad, sortie, (socklen_t)taille)) { trouve = 1; break; }
            }
        }
        p += m->rtm_msglen;
    }
    free(tampon);
    return trouve;
}
