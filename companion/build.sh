#!/bin/bash
# Construit l'appli pour iPhone (arm64) et produit :
#   build/Enceinte-non-signee.ipa   toujours (pour Feather / re-signature ailleurs)
#   build/Enceinte.ipa              si une signature de développement a pu être faite sans interaction
#
# Usage : ./build.sh            (Release)
#         ./build.sh test       (tests de logique sur le Mac seulement : swift test, aucun son)
#
# Variables facultatives :
#   SIGN_ID=<empreinte SHA-1 ou nom>   identité de signature (défaut : celle du profil trouvé)
#   PROFIL=<chemin .mobileprovision>   profil à utiliser (défaut : recherche automatique)
#   NE_PAS_SIGNER=1                    ne produit que l'IPA non signée
set -euo pipefail
cd "$(dirname "$0")"
ICI="$PWD"
SORTIE="$ICI/build"
DD="$SORTIE/DerivedData"

if [[ "${1:-}" == "test" ]]; then
    cd EnceinteCore && exec swift test
fi

command -v xcodegen >/dev/null || { echo "xcodegen introuvable (brew install xcodegen)"; exit 1; }
export USER="${USER:-$(id -un)}"   # xcodegen échoue si USER est vide
xcodegen generate --quiet

mkdir -p "$SORTIE"
echo "==> Compilation (Release, iphoneos, sans signature)"
xcodebuild -project Enceinte.xcodeproj -scheme Enceinte -configuration Release \
    -destination 'generic/platform=iOS' -derivedDataPath "$DD" \
    CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" \
    build -quiet

APP_SRC="$DD/Build/Products/Release-iphoneos/Enceinte.app"
[[ -d "$APP_SRC" ]] || { echo "App introuvable : $APP_SRC"; exit 1; }
BUNDLE_ID=$(/usr/libexec/PlistBuddy -c "Print :CFBundleIdentifier" "$APP_SRC/Info.plist")
NOM=$(/usr/libexec/PlistBuddy -c "Print :CFBundleDisplayName" "$APP_SRC/Info.plist")
echo "    $NOM ($BUNDLE_ID)"

faire_ipa() { # $1 = dossier contenant Payload, $2 = ipa
    rm -f "$2"
    (cd "$1" && /usr/bin/zip -qry "$2" Payload)
}

# --- IPA non signée -----------------------------------------------------------------------
NS="$SORTIE/non-signee"
rm -rf "$NS"; mkdir -p "$NS/Payload"
/usr/bin/ditto "$APP_SRC" "$NS/Payload/Enceinte.app"
faire_ipa "$NS" "$SORTIE/Enceinte-non-signee.ipa"
echo "==> IPA non signée : $SORTIE/Enceinte-non-signee.ipa"

[[ "${NE_PAS_SIGNER:-}" == "1" ]] && exit 0

# --- Recherche d'un profil + identité compatibles (lecture seule, aucun mot de passe) --------
SIG="$SORTIE/signature"
rm -rf "$SIG"; mkdir -p "$SIG/Payload"
IDS=$(security find-identity -v -p codesigning | awk '/[0-9A-F]{40}/{print $2}')

choisir_profil() {
    local p
    for p in ${PROFIL:+"$PROFIL"} \
             "$HOME/Library/Developer/Xcode/UserData/Provisioning Profiles/"*.mobileprovision \
             "$HOME/Library/MobileDevice/Provisioning Profiles/"*.mobileprovision; do
        [[ -f "$p" ]] || continue
        security cms -D -i "$p" > "$SIG/profil.plist" 2>/dev/null || continue
        if /usr/bin/python3 - "$SIG/profil.plist" "$BUNDLE_ID" "$IDS" <<'PY'
import plistlib, sys, hashlib, datetime, fnmatch
d = plistlib.load(open(sys.argv[1], 'rb'))
bid, ids = sys.argv[2], sys.argv[3].split()
ent = d.get('Entitlements', {})
team = d['TeamIdentifier'][0]
motif = ent.get('application-identifier', '')
if d['ExpirationDate'].replace(tzinfo=None) < datetime.datetime.utcnow(): sys.exit(1)
if not ent.get('get-task-allow'): sys.exit(1)               # profil de développement
if not fnmatch.fnmatchcase(team + '.' + bid, motif): sys.exit(1)
certs = [hashlib.sha1(c).hexdigest().upper() for c in d.get('DeveloperCertificates', [])]
communs = [c for c in certs if c in ids]
if not communs: sys.exit(1)
print(communs[0])
open(sys.argv[1] + '.equipe', 'w').write(team)
PY
        then
            printf '%s' "$p" > "$SIG/profil.chemin"; return 0
        fi
    done
    return 1
}

if ! CERT=$(choisir_profil); then
    echo "==> Aucun profil de développement compatible avec $BUNDLE_ID et une identité du trousseau."
    echo "    Seule l'IPA non signée est produite."
    exit 0
fi
CERT=${SIGN_ID:-$CERT}
PROFIL_CHOISI=$(cat "$SIG/profil.chemin")
EQUIPE=$(cat "$SIG/profil.plist.equipe")
echo "==> Profil : $(basename "$PROFIL_CHOISI")  équipe $EQUIPE  identité $CERT"

cat > "$SIG/droits.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>application-identifier</key><string>$EQUIPE.$BUNDLE_ID</string>
  <key>com.apple.developer.team-identifier</key><string>$EQUIPE</string>
  <key>get-task-allow</key><true/>
</dict></plist>
EOF

APP="$SIG/Payload/Enceinte.app"
/usr/bin/ditto "$APP_SRC" "$APP"
cp "$PROFIL_CHOISI" "$APP/embedded.mobileprovision"
find "$APP" -exec /usr/bin/xattr -c {} + 2>/dev/null || true

# Délai de garde : si le trousseau voulait poser une question, on abandonne au lieu d'attendre.
GARDE=()
command -v timeout >/dev/null && GARDE=(timeout 60)
signer() { "${GARDE[@]}" /usr/bin/codesign --force --sign "$CERT" --timestamp=none "$@"; }

ok=1
for f in "$APP"/Frameworks/*.framework "$APP"/Frameworks/*.dylib; do
    [[ -e "$f" ]] || continue
    signer "$f" || ok=0
done
# Extensions (partage, widgets) : chacune porte le profil et ses propres droits. Le profil est un joker
# ($EQUIPE.*), donc leurs identifiants io.github.lebruntho.companion.<nom> sont couverts. Aucun groupe
# d'applis : le profil n'en donne pas.
for x in "$APP"/PlugIns/*.appex; do
    [[ -e "$x" ]] || continue
    XID=$(/usr/libexec/PlistBuddy -c "Print :CFBundleIdentifier" "$x/Info.plist")
    /usr/bin/python3 - "$SIG/profil.plist" "$EQUIPE.$XID" <<'PY' || { echo "    profil incompatible avec $XID"; ok=0; continue; }
import plistlib, sys, fnmatch
d = plistlib.load(open(sys.argv[1], 'rb'))
sys.exit(0 if fnmatch.fnmatchcase(sys.argv[2], d['Entitlements'].get('application-identifier', '')) else 1)
PY
    sed "s|$EQUIPE.$BUNDLE_ID|$EQUIPE.$XID|" "$SIG/droits.plist" > "$SIG/droits-$(basename "$x").plist"
    cp "$PROFIL_CHOISI" "$x/embedded.mobileprovision"
    signer --entitlements "$SIG/droits-$(basename "$x").plist" --generate-entitlement-der "$x" || ok=0
    echo "    extension $XID"
done
signer --entitlements "$SIG/droits.plist" --generate-entitlement-der "$APP" || ok=0

if [[ $ok == 1 ]] && /usr/bin/codesign --verify --deep --strict "$APP" 2>/dev/null; then
    faire_ipa "$SIG" "$SORTIE/Enceinte.ipa"
    echo "==> IPA signée (développement) : $SORTIE/Enceinte.ipa"
    /usr/bin/codesign -dv "$APP" 2>&1 | grep -E "Identifier|TeamIdentifier|Authority=Apple Dev" || true
else
    echo "==> Signature impossible (trousseau verrouillé ? errSecInternalComponent)."
    echo "    Utiliser l'IPA non signée : $SORTIE/Enceinte-non-signee.ipa"
fi
