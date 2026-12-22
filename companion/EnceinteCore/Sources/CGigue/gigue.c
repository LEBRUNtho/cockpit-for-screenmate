#include "gigue.h"

#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>

#define FONDU_TRAMES      240u   // 5 ms à 48 kHz : fondu d'entrée et fondu enchaîné du rattrapage
#define EXTINCTION_TRAMES 64u    // 1,3 ms : extinction douce sur sous-alimentation
#define CORRECTION_MAX    0.003  // ±0,3 % de vitesse au maximum (inaudible)
#define RAMPE_GAIN        (1.0f / 480.0f) // 10 ms pour aller de 0 à 1

struct gigue {
    float *anneau;          // cap * 2 floats
    uint32_t cap;
    uint32_t masque;

    _Atomic uint64_t ecrit; // position d'écriture (trames), écrite par le producteur
    _Atomic uint64_t lu;    // position de lecture (trames), écrite par le consommateur

    _Atomic uint32_t cible;
    _Atomic uint32_t max;
    _Atomic float gain_cible;
    _Atomic int vidage;

    // État propre au consommateur (fil audio uniquement).
    int attente;
    int a_deja_joue;
    double frac;
    float enveloppe;        // fondu d'entrée 0..1
    float gain_courant;
    float dernier_g, dernier_d;
    uint32_t extinction;    // trames restantes d'extinction après sous-alimentation

    // Statistiques (relaxées).
    _Atomic uint64_t st_sous_alim;
    _Atomic uint64_t st_rattrapages;
    _Atomic uint64_t st_jetees;
    _Atomic uint64_t st_refusees;
    _Atomic uint64_t st_rendues;
    _Atomic int st_attente;
};

static uint32_t puissance2(uint32_t v) {
    uint32_t p = 1;
    while (p < v && p < (1u << 30)) p <<= 1;
    return p;
}

gigue_t *gigue_creer(uint32_t capacite_trames) {
    gigue_t *g = calloc(1, sizeof(gigue_t));
    if (!g) return NULL;
    g->cap = puissance2(capacite_trames < 1024 ? 1024 : capacite_trames);
    g->masque = g->cap - 1;
    g->anneau = calloc((size_t)g->cap * 2, sizeof(float));
    if (!g->anneau) { free(g); return NULL; }
    atomic_init(&g->ecrit, 0);
    atomic_init(&g->lu, 0);
    atomic_init(&g->cible, 4800);
    atomic_init(&g->max, 9600);
    atomic_init(&g->gain_cible, 1.0f);
    atomic_init(&g->vidage, 0);
    g->attente = 1;
    g->gain_courant = 1.0f;
    atomic_init(&g->st_attente, 1);
    return g;
}

void gigue_detruire(gigue_t *g) {
    if (!g) return;
    free(g->anneau);
    free(g);
}

uint32_t gigue_capacite(const gigue_t *g) { return g->cap; }

void gigue_configurer(gigue_t *g, uint32_t cible_trames, uint32_t max_trames) {
    uint32_t plafond = g->cap - g->cap / 8;
    if (cible_trames < FONDU_TRAMES * 2) cible_trames = FONDU_TRAMES * 2;
    if (cible_trames > plafond / 2) cible_trames = plafond / 2;
    if (max_trames < cible_trames + FONDU_TRAMES * 2) max_trames = cible_trames + FONDU_TRAMES * 2;
    if (max_trames > plafond) max_trames = plafond;
    atomic_store_explicit(&g->cible, cible_trames, memory_order_relaxed);
    atomic_store_explicit(&g->max, max_trames, memory_order_relaxed);
}

void gigue_regler_gain(gigue_t *g, float gain) {
    if (!(gain >= 0.0f)) gain = 0.0f; // NaN compris
    if (gain > 1.0f) gain = 1.0f;
    atomic_store_explicit(&g->gain_cible, gain, memory_order_relaxed);
}

void gigue_demander_vidage(gigue_t *g) {
    atomic_store_explicit(&g->vidage, 1, memory_order_release);
}

static void reinitialiser_consommateur(gigue_t *g) {
    uint64_t e = atomic_load_explicit(&g->ecrit, memory_order_acquire);
    atomic_store_explicit(&g->lu, e, memory_order_release);
    g->attente = 1;
    g->frac = 0.0;
    g->enveloppe = 0.0f;
    g->extinction = 0;
    g->dernier_g = g->dernier_d = 0.0f;
    atomic_store_explicit(&g->st_attente, 1, memory_order_relaxed);
}

void gigue_vider_hors_rendu(gigue_t *g) {
    atomic_store_explicit(&g->vidage, 0, memory_order_relaxed);
    reinitialiser_consommateur(g);
    g->gain_courant = atomic_load_explicit(&g->gain_cible, memory_order_relaxed);
}

uint32_t gigue_ecrire_s16(gigue_t *g, const int16_t *src, uint32_t trames) {
    uint64_t e = atomic_load_explicit(&g->ecrit, memory_order_relaxed);
    uint64_t l = atomic_load_explicit(&g->lu, memory_order_acquire);
    uint64_t occupe = e - l;
    uint64_t libre = occupe >= g->cap ? 0 : g->cap - occupe;
    uint32_t n = trames < libre ? trames : (uint32_t)libre;
    const float k = 1.0f / 32768.0f;
    for (uint32_t i = 0; i < n; i++) {
        uint32_t idx = (uint32_t)((e + i) & g->masque) * 2;
        g->anneau[idx]     = (float)src[2 * i] * k;
        g->anneau[idx + 1] = (float)src[2 * i + 1] * k;
    }
    atomic_store_explicit(&g->ecrit, e + n, memory_order_release);
    if (n < trames) atomic_fetch_add_explicit(&g->st_refusees, trames - n, memory_order_relaxed);
    return n;
}

static inline float echantillon(const gigue_t *g, uint64_t pos, int canal) {
    return g->anneau[(uint32_t)(pos & g->masque) * 2 + canal];
}

void gigue_rendre(gigue_t *g, float *gauche, float *droite, uint32_t trames) {
    if (atomic_exchange_explicit(&g->vidage, 0, memory_order_acq_rel)) {
        reinitialiser_consommateur(g);
    }
    const uint32_t cible = atomic_load_explicit(&g->cible, memory_order_relaxed);
    const uint32_t maxi = atomic_load_explicit(&g->max, memory_order_relaxed);
    const float gain_cible = atomic_load_explicit(&g->gain_cible, memory_order_relaxed);

    uint64_t lu = atomic_load_explicit(&g->lu, memory_order_relaxed);
    const uint64_t ecrit = atomic_load_explicit(&g->ecrit, memory_order_acquire);
    uint64_t dispo = ecrit - lu;

    // Rattrapage : trop de retard accumulé -> on saute à la cible avec un fondu enchaîné.
    uint32_t xf_restant = 0;
    uint64_t saut = 0;
    if (!g->attente && dispo > maxi) {
        saut = dispo - cible;
        xf_restant = trames < FONDU_TRAMES ? trames : FONDU_TRAMES;
        atomic_fetch_add_explicit(&g->st_rattrapages, 1, memory_order_relaxed);
        atomic_fetch_add_explicit(&g->st_jetees, saut, memory_order_relaxed);
        g->frac = 0.0;
    }
    const uint32_t xf_total = xf_restant;

    // Correction de vitesse proportionnelle à l'écart (calculée une fois par bloc).
    double rapport = 1.0;
    if (!g->attente && cible > 0) {
        double ecart = ((double)dispo - (double)cible) / (double)cible;
        double adj = ecart * CORRECTION_MAX;
        if (adj > CORRECTION_MAX) adj = CORRECTION_MAX;
        if (adj < -CORRECTION_MAX) adj = -CORRECTION_MAX;
        rapport = 1.0 + adj;
    }

    for (uint32_t i = 0; i < trames; i++) {
        // Rampe de gain.
        if (g->gain_courant < gain_cible) {
            g->gain_courant += RAMPE_GAIN;
            if (g->gain_courant > gain_cible) g->gain_courant = gain_cible;
        } else if (g->gain_courant > gain_cible) {
            g->gain_courant -= RAMPE_GAIN;
            if (g->gain_courant < gain_cible) g->gain_courant = gain_cible;
        }

        if (g->attente) {
            if (dispo >= cible && cible > 0) {
                g->attente = 0;
                g->a_deja_joue = 1;
                g->enveloppe = 0.0f;
                g->frac = 0.0;
                atomic_store_explicit(&g->st_attente, 0, memory_order_relaxed);
            } else {
                float sg = 0.0f, sd = 0.0f;
                if (g->extinction > 0) {
                    float f = (float)g->extinction / (float)EXTINCTION_TRAMES;
                    sg = g->dernier_g * f;
                    sd = g->dernier_d * f;
                    g->extinction--;
                }
                gauche[i] = sg;
                if (droite != gauche) droite[i] = sd;
                continue;
            }
        }

        // Il faut 2 trames (+ l'éventuel saut) pour interpoler.
        if (dispo < 2 + saut) {
            if (g->a_deja_joue) atomic_fetch_add_explicit(&g->st_sous_alim, 1, memory_order_relaxed);
            g->attente = 1;
            g->extinction = EXTINCTION_TRAMES;
            atomic_store_explicit(&g->st_attente, 1, memory_order_relaxed);
            xf_restant = 0;
            saut = 0;
            i--; // rejoue cette trame dans la branche « attente » (extinction)
            continue;
        }

        float f = (float)g->frac;
        float sg = echantillon(g, lu, 0) + (echantillon(g, lu + 1, 0) - echantillon(g, lu, 0)) * f;
        float sd = echantillon(g, lu, 1) + (echantillon(g, lu + 1, 1) - echantillon(g, lu, 1)) * f;

        if (xf_restant > 0) {
            // Fondu enchaîné : ancienne position qui s'éteint, nouvelle (après le saut) qui monte.
            uint64_t ln = lu + saut;
            float ng = echantillon(g, ln, 0) + (echantillon(g, ln + 1, 0) - echantillon(g, ln, 0)) * f;
            float nd = echantillon(g, ln, 1) + (echantillon(g, ln + 1, 1) - echantillon(g, ln, 1)) * f;
            float w = (float)(xf_total - xf_restant + 1) / (float)(xf_total + 1);
            sg = sg * (1.0f - w) + ng * w;
            sd = sd * (1.0f - w) + nd * w;
            xf_restant--;
            if (xf_restant == 0) {
                lu += saut;
                dispo -= saut;
                saut = 0;
            }
        }

        if (g->enveloppe < 1.0f) {
            g->enveloppe += 1.0f / (float)FONDU_TRAMES;
            if (g->enveloppe > 1.0f) g->enveloppe = 1.0f;
        }
        float k = g->enveloppe * g->gain_courant;
        sg *= k;
        sd *= k;
        g->dernier_g = sg;
        g->dernier_d = sd;
        gauche[i] = sg;
        if (droite != gauche) droite[i] = sd; else gauche[i] = 0.5f * (sg + sd);

        g->frac += rapport;
        while (g->frac >= 1.0 && dispo > 0) {
            g->frac -= 1.0;
            lu++;
            dispo--;
        }
    }

    // Si un saut n'a pas pu être appliqué en entier (bloc très court), on l'applique maintenant.
    if (saut > 0 && dispo >= saut) { lu += saut; dispo -= saut; }

    atomic_store_explicit(&g->lu, lu, memory_order_release);
    atomic_fetch_add_explicit(&g->st_rendues, trames, memory_order_relaxed);
}

void gigue_lire_stats(const gigue_t *g, gigue_stats_t *s) {
    gigue_t *m = (gigue_t *)g;
    uint64_t e = atomic_load_explicit(&m->ecrit, memory_order_acquire);
    uint64_t l = atomic_load_explicit(&m->lu, memory_order_acquire);
    s->niveau_trames = e >= l ? e - l : 0;
    s->sous_alimentations = atomic_load_explicit(&m->st_sous_alim, memory_order_relaxed);
    s->rattrapages = atomic_load_explicit(&m->st_rattrapages, memory_order_relaxed);
    s->trames_jetees = atomic_load_explicit(&m->st_jetees, memory_order_relaxed);
    s->trames_refusees = atomic_load_explicit(&m->st_refusees, memory_order_relaxed);
    s->trames_ecrites = e;
    s->trames_rendues = atomic_load_explicit(&m->st_rendues, memory_order_relaxed);
    s->en_attente = atomic_load_explicit(&m->st_attente, memory_order_relaxed);
    s->cible_trames = (int32_t)atomic_load_explicit(&m->cible, memory_order_relaxed);
    s->max_trames = (int32_t)atomic_load_explicit(&m->max, memory_order_relaxed);
}
