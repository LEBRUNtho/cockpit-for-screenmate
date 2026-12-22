// Tampon de gigue audio temps réel (un producteur = le réseau, un consommateur = le rendu audio).
//
// - Stockage : anneau de trames stéréo float entrelacées, indices 64 bits monotones atomiques.
// - Rendu (gigue_rendre) : sans allocation, sans verrou, sans appel système : sûr pour le fil audio.
// - Pré-remplissage jusqu'à la latence cible, puis lecture avec une correction de vitesse très
//   douce (±0,3 % maximum, interpolation linéaire) qui ramène le niveau vers la cible : absorbe
//   la dérive d'horloge boîtier/iPhone sans saut audible.
// - Si le tampon dépasse le maximum (rafale réseau), on saute l'excédent d'un coup avec un fondu
//   enchaîné de 5 ms (pas de clic) et on revient à la cible.
// - Si le tampon se vide : on éteint en 1,3 ms à partir du dernier échantillon (pas de clic), on
//   rend du silence et on se remet en pré-remplissage ; reprise en fondu de 5 ms.
// - Gain (volume / coupure hors Bluetooth) appliqué avec une rampe de 10 ms.
#ifndef GIGUE_H
#define GIGUE_H

#include <stdint.h>
#include "passerelle.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct gigue gigue_t;

typedef struct {
    uint64_t niveau_trames;        // trames (échantillons par canal) en attente dans le tampon
    uint64_t sous_alimentations;   // nombre de fois où le tampon s'est vidé en cours de lecture
    uint64_t rattrapages;          // nombre de sauts (tampon trop plein)
    uint64_t trames_jetees;        // trames jetées par les rattrapages
    uint64_t trames_refusees;      // trames arrivées alors que l'anneau était plein
    uint64_t trames_ecrites;       // total reçu du réseau
    uint64_t trames_rendues;       // total produit par le rendu (silence compris)
    int32_t  en_attente;           // 1 = pré-remplissage (silence), 0 = lecture
    int32_t  cible_trames;
    int32_t  max_trames;
} gigue_stats_t;

/// capacite_trames est arrondie à la puissance de 2 supérieure. Renvoie NULL si échec d'allocation.
gigue_t *gigue_creer(uint32_t capacite_trames);
void gigue_detruire(gigue_t *g);
uint32_t gigue_capacite(const gigue_t *g);

/// Réglage de la latence (fil quelconque). max est forcé > cible et < capacité.
void gigue_configurer(gigue_t *g, uint32_t cible_trames, uint32_t max_trames);
/// Gain 0..1 (fil quelconque). 0 = coupé (on continue à rendre du silence).
void gigue_regler_gain(gigue_t *g, float gain);
/// Demande au rendu de tout jeter et de repartir en pré-remplissage (fil quelconque).
void gigue_demander_vidage(gigue_t *g);
/// Vide immédiatement : à n'appeler QUE quand le rendu est arrêté (moteur audio stoppé, tests).
void gigue_vider_hors_rendu(gigue_t *g);

/// Producteur : PCM 16 bits signé, stéréo entrelacé. Renvoie le nombre de trames acceptées.
uint32_t gigue_ecrire_s16(gigue_t *g, const int16_t *entrelace, uint32_t trames);

/// Consommateur (fil audio) : remplit deux canaux non entrelacés. droite peut valoir gauche (mono).
void gigue_rendre(gigue_t *g, float *gauche, float *droite, uint32_t trames);

void gigue_lire_stats(const gigue_t *g, gigue_stats_t *sortie);

#ifdef __cplusplus
}
#endif

#endif
