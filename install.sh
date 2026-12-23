#!/bin/sh
# Installeert of werkt JARVIS bij op Debian, Ubuntu en andere Linux-systemen (x64 en arm64).
# Bestaande gegevens blijven altijd staan. Hulp: sh install.sh --help
set -eu
REPO="${JARVIS_REPO:-Sjefke123/jarvis-ultimate}"
MODE=""; PREFIX=""; DATA=""; FROM="https://github.com/$REPO/releases/latest/download"; PORT=""; HOST=""; SERVICE=1; REMOVE=0; NODE_MIN=2218

say() { printf '%s\n' "$*"; }
die() { printf 'Fout: %s\n' "$*" >&2; exit 1; }
help() { cat <<'H'
Gebruik: sh install.sh [opties]
  --user            alleen voor deze gebruiker (standaard zonder root)
  --system          voor de hele computer, als dienst met eigen gebruiker "jarvis" (standaard als root)
  --lan             bereikbaar maken in je eigen netwerk (nodig voor je telefoon)
  --port <nummer>   andere poort dan 7700
  --prefix <map>    map voor het programma
  --data <map>      map voor je gegevens
  --from <map|url>  installeren uit een map of ander adres (met latest.json en het pakket)
  --no-service      geen systemd-dienst maken
  --uninstall       programma en dienst verwijderen; je gegevens blijven staan
H
}
while [ $# -gt 0 ]; do case "$1" in
  --user) MODE=user;; --system) MODE=system;; --lan) HOST=0.0.0.0;; --no-service) SERVICE=0;; --uninstall) REMOVE=1;;
  --port|--prefix|--data|--from) [ $# -ge 2 ] || die "$1 heeft een waarde nodig."; case "$1" in --port) PORT=$2;; --prefix) PREFIX=$2;; --data) DATA=$2;; --from) FROM=${2%/};; esac; shift;;
  -h|--help) help; exit 0;; *) help >&2; die "onbekende optie $1";; esac; shift; done
case "$PORT" in *[!0-9]*) die "ongeldige poort: $PORT";; esac

UID_=$(id -u); [ -n "$MODE" ] || { [ "$UID_" = 0 ] && MODE=system || MODE=user; }
if [ "$MODE" = system ]; then
  [ "$UID_" = 0 ] || die "--system heeft root nodig: sudo sh install.sh --system"
  PREFIX=${PREFIX:-/opt/jarvis}; DATA=${DATA:-/var/lib/jarvis}; LINK=/usr/local/bin/jarvis; UNIT=/etc/systemd/system/jarvis.service; SC="systemctl"
else
  PREFIX=${PREFIX:-$HOME/.local/share/jarvis-app}; DATA=${DATA:-${XDG_DATA_HOME:-$HOME/.local/share}/jarvis}; LINK=$HOME/.local/bin/jarvis; UNIT=$HOME/.config/systemd/user/jarvis.service; SC="systemctl --user"
fi
case "$PREFIX$DATA" in *[\'\"\ \$\`\\%]*) die "kies mappen zonder spaties of bijzondere tekens.";; esac
case "$PREFIX" in /?*/?*) ;; *) die "ongeldige programmamap: $PREFIX";; esac
case "$DATA/" in "$PREFIX"/*) die "de gegevensmap mag niet in de programmamap liggen.";; esac
have() { command -v "$1" >/dev/null 2>&1; }
has_systemd() { [ "$SERVICE" = 1 ] && have systemctl && $SC show-environment >/dev/null 2>&1; }

if [ "$REMOVE" = 1 ]; then
  [ -f "$PREFIX/launcher.mjs" ] || [ -f "$UNIT" ] || die "JARVIS is niet gevonden in $PREFIX."
  if [ -f "$UNIT" ] && has_systemd; then $SC disable --now jarvis.service >/dev/null 2>&1 || true; rm -f "$UNIT"; $SC daemon-reload || true; fi
  [ "$(readlink "$LINK" 2>/dev/null || true)" = "$PREFIX/bin/jarvis" ] && rm -f "$LINK"
  if [ -f "$PREFIX/launcher.mjs" ]; then for x in versions node bin current current.new launcher.mjs current.txt previous.txt probation.txt failed.txt launcher.log launcher.old.log; do rm -rf "${PREFIX:?}/$x"; done; rmdir "$PREFIX" 2>/dev/null || true; fi
  say "JARVIS is verwijderd. Je gegevens staan nog in $DATA"; exit 0
fi

have tar || die "tar ontbreekt."; have sha256sum || die "sha256sum ontbreekt."
case "$FROM" in https://*) have curl || have wget || die "installeer eerst curl: sudo apt install curl";; http://*) die "een onveilig http-adres wordt niet gebruikt.";; *) [ -d "$FROM" ] || die "map niet gevonden: $FROM"; FROM=$(cd "$FROM" && pwd);; esac
get() { # bron doel
  case "$1" in https://*) if have curl; then curl -fsSL --proto '=https' --retry 3 -o "$2" "$1"; else wget -q --https-only -O "$2" "$1"; fi;; *) cp "$1" "$2";; esac || die "ophalen mislukt: $1"; }
TMP=$(mktemp -d); STAGE=""; trap 'rm -rf "$TMP" ${STAGE:+"$STAGE"}' EXIT; trap 'exit 1' INT TERM

mkdir -p "$PREFIX/versions" "$PREFIX/bin"
node_ok() { [ -x "$1" ] && [ "$("$1" -p 'const v=process.versions.node.split(".");v[0]*100+ +v[1]' 2>/dev/null || echo 0)" -ge "$NODE_MIN" ]; }
NODE=""; for n in "$PREFIX/node/bin/node" "$(command -v node 2>/dev/null || true)"; do [ -n "$n" ] && node_ok "$n" && { NODE=$n; break; }; done
# De dienstgebruiker mag niet afhankelijk zijn van een Node in iemands thuismap.
[ "$MODE" = system ] && case "$NODE" in /usr/*|/opt/*) ;; *) NODE="";; esac
if [ -z "$NODE" ]; then
  case "$(uname -m)" in x86_64|amd64) A=x64;; aarch64|arm64) A=arm64;; *) die "deze processor ($(uname -m)) wordt niet ondersteund.";; esac
  N=https://nodejs.org/dist/latest-v22.x; say "Node.js ophalen..."; get "$N/SHASUMS256.txt" "$TMP/sums"
  F=$(sed -n "s/^[0-9a-f]*  \(node-v[0-9.]*-linux-$A\.tar\.gz\)$/\1/p" "$TMP/sums"); [ -n "$F" ] || die "geen Node.js gevonden voor linux-$A."
  get "$N/$F" "$TMP/$F"; (cd "$TMP" && grep "  $F\$" sums | sha256sum -c - >/dev/null) || die "het controlegetal van Node.js klopt niet."
  rm -rf "$PREFIX/node.new"; mkdir "$PREFIX/node.new"; tar -xzf "$TMP/$F" -C "$PREFIX/node.new" --strip-components=1; rm -rf "$PREFIX/node"; mv "$PREFIX/node.new" "$PREFIX/node"; NODE=$PREFIX/node/bin/node
fi

say "JARVIS ophalen..."; get "$FROM/latest.json" "$TMP/latest.json"
field() { "$NODE" -e 'const j=JSON.parse(require("fs").readFileSync(process.argv[1],"utf8"));process.stdout.write(String(process.argv[2].split(".").reduce((a,k)=>a?.[k],j)??""))' "$TMP/latest.json" "$1"; }
V=$(field version); F=$(field core.file); H=$(field core.sha256)
printf '%s' "$V" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$' || die "ongeldige versie in latest.json."; printf '%s' "$F" | grep -Eq '^[A-Za-z0-9._-]+\.tgz$' || die "ongeldige bestandsnaam in latest.json."; printf '%s' "$H" | grep -Eq '^[0-9a-f]{64}$' || die "controlegetal ontbreekt in latest.json."
get "$FROM/$F" "$TMP/$F"; [ "$(sha256sum "$TMP/$F" | cut -d' ' -f1)" = "$H" ] || die "het controlegetal van $F klopt niet. Er is niets geïnstalleerd."
STAGE=$PREFIX/versions/.$V; rm -rf "$STAGE"; mkdir -p "$STAGE"; tar -xzf "$TMP/$F" -C "$STAGE" --no-same-owner
say "Versie $V testen..."; mkdir "$TMP/data"
"$NODE" --disable-warning=ExperimentalWarning "$STAGE/dist/jarvis.mjs" selftest --data "$TMP/data" >"$TMP/test.log" 2>&1 || { tail -20 "$TMP/test.log" >&2; die "de zelftest van versie $V is mislukt. Er is niets veranderd."; }

RUNNING=0; if [ -f "$UNIT" ] && has_systemd && $SC is-active --quiet jarvis.service; then RUNNING=1; $SC stop jarvis.service; fi
OLD=$(cat "$PREFIX/current.txt" 2>/dev/null || true); cp "$STAGE/launcher.mjs" "$PREFIX/launcher.mjs.new"; mv "$PREFIX/launcher.mjs.new" "$PREFIX/launcher.mjs"
rm -rf "$PREFIX/versions/$V"; mv "$STAGE" "$PREFIX/versions/$V"; STAGE=""
if [ -n "$OLD" ] && [ "$OLD" != "$V" ] && [ -d "$PREFIX/versions/$OLD" ]; then printf '%s\n' "$OLD" >"$PREFIX/previous.txt"; printf '%s\n' "$V" >"$PREFIX/probation.txt"; fi
printf '%s\n' "$V" >"$PREFIX/current.tmp"; mv "$PREFIX/current.tmp" "$PREFIX/current.txt"; ln -sfn "versions/$V" "$PREFIX/current"

NEW=1; [ -e "$DATA/jarvis.db" ] && NEW=0
if [ "$MODE" = system ]; then
  id jarvis >/dev/null 2>&1 || useradd --system --home-dir "$DATA" --no-create-home --shell /usr/sbin/nologin jarvis
  [ -d "$DATA" ] || install -d -m 700 -o jarvis -g jarvis "$DATA"; chown -R jarvis: "$PREFIX"
  AS='if [ "$(id -u)" = 0 ]; then exec runuser -u jarvis -- env HOME="$JARVIS_DATA" JARVIS_DATA="$JARVIS_DATA" "$0" "$@"; fi'
else [ -d "$DATA" ] || { mkdir -p "$DATA"; chmod 700 "$DATA"; }; AS=:; fi
cat >"$PREFIX/bin/jarvis" <<W
#!/bin/sh
export JARVIS_DATA="\${JARVIS_DATA:-$DATA}"
$AS
exec "$NODE" "$PREFIX/launcher.mjs" "\$@"
W
chmod 755 "$PREFIX/bin/jarvis"
if [ ! -e "$LINK" ] || [ "$(readlink "$LINK" 2>/dev/null || true)" = "$PREFIX/bin/jarvis" ]; then mkdir -p "$(dirname "$LINK")"; ln -sfn "$PREFIX/bin/jarvis" "$LINK"; else say "Let op: $LINK bestaat al en is niet veranderd. Gebruik $PREFIX/bin/jarvis"; fi

# Bij bijwerken blijven eerder gekozen poort en netwerk staan.
if [ -f "$UNIT" ]; then OLDX=$(sed -n 's/^ExecStart=//p' "$UNIT"); [ -n "$PORT" ] || PORT=$(printf '%s' "$OLDX" | sed -n 's/.*--port \([0-9]*\).*/\1/p'); [ -n "$HOST" ] || HOST=$(printf '%s' "$OLDX" | sed -n 's/.*--host \([0-9.]*\).*/\1/p'); fi
ARGS="serve${PORT:+ --port $PORT}${HOST:+ --host $HOST}"
if has_systemd; then
  mkdir -p "$(dirname "$UNIT")"
  { printf '%s\n' '[Unit]' 'Description=JARVIS Ultimate' 'After=network-online.target' 'Wants=network-online.target' '' '[Service]' "ExecStart=$PREFIX/bin/jarvis $ARGS" "Environment=JARVIS_DATA=$DATA" 'Restart=on-failure' 'RestartSec=5' 'TimeoutStopSec=30' 'KillMode=mixed'
    if [ "$MODE" = system ]; then printf '%s\n' 'User=jarvis' 'Group=jarvis' "Environment=HOME=$DATA" "WorkingDirectory=$DATA" 'NoNewPrivileges=yes' 'ProtectSystem=strict' "ReadWritePaths=$DATA $PREFIX" 'ProtectHome=yes' 'PrivateTmp=yes' 'ProtectKernelTunables=yes' 'ProtectKernelModules=yes' 'ProtectControlGroups=yes' 'RestrictSUIDSGID=yes' 'UMask=0077'; fi
    printf '%s\n' '' '[Install]'; if [ "$MODE" = system ]; then echo 'WantedBy=multi-user.target'; else echo 'WantedBy=default.target'; fi; } >"$UNIT"
  $SC daemon-reload; $SC enable jarvis.service >/dev/null 2>&1; $SC restart jarvis.service; [ "$MODE" = user ] && have loginctl && loginctl enable-linger >/dev/null 2>&1 || true
  say "JARVIS $V draait als dienst."
else say "JARVIS $V is geïnstalleerd. Starten: $PREFIX/bin/jarvis $ARGS"; fi
say "Open op deze computer: http://127.0.0.1:${PORT:-7700}"
[ "$NEW" = 1 ] && [ "$MODE" = system ] && say "Eerste keer vanaf een andere computer? De installatiecode staat in: sudo journalctl -u jarvis"
say "Gegevens: $DATA"
