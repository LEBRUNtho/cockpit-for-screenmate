// Adresse IPv4 de la passerelle du Wi-Fi (en0) : en CarPlay sans fil, c'est le boîtier lui-même.
// Lue dans la table de routage du noyau ; fonctionne aussi quand un VPN (Tailscale) tient la route par défaut.
#ifndef PASSERELLE_H
#define PASSERELLE_H
#include <stddef.h>
#ifdef __cplusplus
extern "C" {
#endif
/// Écrit l'adresse (« 192.168.49.14 ») dans `sortie` ; renvoie 1 si trouvée, 0 sinon.
int passerelle_wifi(const char *interface, char *sortie, size_t taille);
#ifdef __cplusplus
}
#endif
#endif
