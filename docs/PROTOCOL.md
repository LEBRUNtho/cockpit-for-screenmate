# Service média de Cockpit (port 8889)

Servi par l'appli Cockpit du boîtier (`cockpit/app/src/main/java/io/github/lebruntho/cockpit/media/`), y compris quand
Cockpit est en veille. HTTP/1.1 simple, une requête par connexion (`Connection: close`).

- **Adresses** : par le Wi-Fi du point d'accès du boîtier ou par Tailscale. Par la SIM, la connexion est fermée sans réponse.
- **Association** : en-tête `X-Cockpit-Code` avec le code affiché dans ⚙ > Avancé. Tiret, espaces et majuscules ne comptent
  pas. Une adresse qui a donné le bon code est reconnue 12 h sans l'en-tête (widgets, extension de partage). Sinon :
  `401 {"ok":false,"raison":"iPhone non associé"}`. Après 10 codes faux : `429` pendant une minute.
- **Tout ce qui n'est pas listé ici** : `404 {"ok":false,"raison":"inconnu"}`. Corps de requête : 4 Ko au plus (413 au-delà).
- **Session concernée** : la session média active du boîtier, celle du mini-lecteur de Cockpit (celle qui joue, sinon
  la dernière mise en pause ; CarPlay et le Bluetooth exclus).
- **Langue** : le texte de `raison` suit la langue du boîtier (français ou anglais) ; se fier au code HTTP, pas au texte.
- **Pas de volume** : il reste celui de l'iPhone et de la Tesla.

## GET /etat[?depuis=N]

```json
{"version":7,"lecture":false,"titre":"Me at the zoo","artiste":"jawed","appli":"YouTube ReVanced",
 "duree_ms":19000,"position_ms":6294,"position_a_ms":1796493691268,"vitesse":1.00,"pochette":"62afb5a2",
 "peut":{"suivant":true,"precedent":false,"deplacer":true}}
```

- `version` : entier qui augmente à tout changement de titre, d'artiste, d'appli, de lecture/pause, de pochette, de
  durée, de capacités (`peut`) ou à un SAUT de position (écart de plus de 1,5 s avec la position attendue). Il repart
  de 0 quand Cockpit redémarre : si la version reçue est plus petite que la dernière connue, repartir sans `depuis`.
- `titre`, `artiste`, `appli`, `duree_ms`, `position_ms`, `pochette` : `null` quand il n'y a rien (aucune session :
  tout est `null`, `lecture` faux).
- `position_ms` est déjà extrapolée à l'instant de la réponse ; `position_a_ms` est l'horloge murale du boîtier à cet
  instant (ms depuis 1970). En lecture, la position courante vaut
  `position_ms + (maintenant - instant de réception) × vitesse` ; ne pas comparer `position_a_ms` à l'horloge de
  l'iPhone (les deux horloges peuvent différer).
- `pochette` : empreinte courte (8 caractères hexadécimaux) de l'image ; elle change quand l'image change. La
  recharger par `GET /pochette` seulement quand l'empreinte change.
- **Attente longue** : avec `?depuis=N`, la réponse est retenue jusqu'à ce que `version` dépasse N, 25 s au plus
  (au bout de 25 s : réponse normale, même version). Prévoir un délai client de 35 s. `depuis` non numérique : 409.

## GET /pochette

`200`, `Content-Type: image/jpeg`, 600 px de côté au plus. `404` s'il n'y en a pas.

## POST /commande/…

| Chemin | Effet |
|---|---|
| `/commande/lecture`, `/commande/pause`, `/commande/basculer` | lecture, pause, l'un ou l'autre |
| `/commande/suivant`, `/commande/precedent` | piste suivante / précédente |
| `/commande/avancer?s=10`, `/commande/reculer?s=10` | saut relatif en secondes (10 par défaut, 0 à 3600), borné à [0, durée] |
| `/commande/aller?ms=N` | position absolue en millisecondes |

Réponses : `200 {"ok":true}` (commande transmise à l'appli : l'effet se lit dans `/etat`, version suivante) ou
`409 {"ok":false,"raison":"…"}` : « aucune lecture en cours », « pas de piste suivante », « pas de piste
précédente », « déplacement impossible dans cette appli », « paramètre s invalide », « paramètre ms invalide ».
Pas de corps à envoyer.

## POST /ouvrir

Corps JSON `{"url":"https://…"}`. Ouvre le lien dans YouTube (ReVanced s'il est installé, sinon l'officiel) sur l'écran de Cockpit (écran virtuel) et lance
la lecture, sans changer la source d'écran de la Tesla (marche Cockpit en veille).

- `200 {"ok":true}` : ouvert.
- `422 {"ok":false,"raison":"lien refusé"}` : le lien n'est pas en `https` avec pour hôte EXACT `youtube.com`,
  `www.youtube.com`, `m.youtube.com`, `music.youtube.com` ou `youtu.be` (pas d'identifiants, pas de port autre que
  443, pas d'espace ; JSON mal formé ou sans clé `url` : 422 aussi).
- `409 {"ok":false,"raison":"…"}` : Cockpit pas prêt ou ouverture impossible.
