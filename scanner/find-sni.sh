#!/bin/sh
# Finds websites hosted close to this server that can serve as the REALITY camouflage domain, and
# ranks them by how likely they are to stay online. Writes the best ones to sni-candidates.tsv:
#   domain <TAB> score <TAB> ip <TAB> reasons        (best first)
#
# Runs once, before `init` on the very first start. `init` waits for this container to succeed, so
# finding nothing is not a failure: there is a default domain. The one thing that does stop the
# first start is a DOMAIN that doesn't point at this server, see check_own_domain().
#
#   --force    scan now, whatever the settings
#   --watch    keep running, and scan whenever the portal asks for it
set -u

DATA_DIR=${DATA_DIR:-/etc/xray}
IDENTITY_FILE=$DATA_DIR/identity.env
CANDIDATES_FILE=$DATA_DIR/sni-candidates.tsv
# The portal puts a new id in the request file; we copy it to the done file when finished.
REQUEST_FILE=$DATA_DIR/tls/scan-request
DONE_FILE=$DATA_DIR/sni-scan-done

# Deliberately small and slow: some providers treat port scanning as abuse.
ADDRESSES_PER_SIDE=256
THREADS=20
MAX_VERIFY=80
MAX_AGE_LOOKUPS=25
MAX_RESULTS=10

# Overridable so the ranking can be tested without scanning anything.
SCAN_COMMAND=${SCAN_COMMAND:-scan_nearby}
CURL_OPTS=${CURL_OPTS:-}

# Names Xray itself warns about, plus Google: censors know which addresses big tech really uses.
FLAGGED='apple|icloud|microsoft|google|\.(ru|ir|cn)$'
# Other people's proxies.
PROXIES='vpn|proxy|v2ray|xray|vless|vmess|trojan|reality|hiddify|shadowsocks|wireguard|marzban|singbox|sing-box|tunnel'
# Dynamic DNS, free TLDs and hosting providers' automatic hostnames: not stable websites.
THROWAWAY='\.(tk|ml|ga|cf|gq|local|localhost|internal|lan|test|example|invalid)$|(^|\.)(duckdns\.org|ddns\.net|no-ip\.(org|com|biz)|hopto\.org|zapto\.org|sytes\.net|dynu\.(net|com)|freeddns\.org|mooo\.com|nip\.io|sslip\.io|vultrusercontent\.com|linodeusercontent\.com|googleusercontent\.com|amazonaws\.com|contaboserver\.net|your-server\.de|ondigitalocean\.app)$'
# Low-profile, trustworthy and rarely blocked.
INSTITUTIONS='\.(edu|gov)$|\.(edu|ac|gov)\.[a-z]+$|univ|college|librar|museum|touris'
DEFAULT_PAGES='Welcome to nginx|Apache2? .*Default Page|It works!|IIS Windows|Test Page for|Index of /|Plesk|cPanel|Site not found|Domain parked|domain is for sale|CyberPanel|Welcome to CentOS'

log() { echo "[scanner] $*"; }

# The addresses around $1, nearest first.
nearby_addresses() {
  echo "$1" | awk -F. -v n="$ADDRESSES_PER_SIDE" '
    function ip(x) { return int(x/16777216)%256 "." int(x/65536)%256 "." int(x/256)%256 "." x%256 }
    { b = (($1*256+$2)*256+$3)*256+$4
      for (i = 1; i <= n; i++) {
        if (b-i >= 16777216)  print ip(b-i)
        if (b+i < 3758096384) print ip(b+i)
      } }'
}

# Prints "ip name" for each neighbour offering TLS 1.3 + HTTP/2. Reads the log rather than the CSV
# because the scanner can exit before its last CSV line is written.
scan_nearby() {
  nearby_addresses "$1" > "$WORK/addresses"
  ( cd "$WORK" && timeout 240 RealiTLScanner -in addresses -thread "$THREADS" -timeout 3 -out "" ) \
    | sed -n 's/.* feasible=true ip=\([0-9.]*\) .* cert-domain=\([^ ]*\) .*/\1 \2/p'
}

# stdin "ip name" -> stdout "ip domain". The certificate isn't verified at this point, so any name
# may be fake; verify() settles that.
filter_names() {
  tr 'A-Z' 'a-z' \
    | awk '{ if ($2 ~ /^\*\./) { d = substr($2, 3); print $1, d; print $1, "www." d } else print $1, $2 }' \
    | awk -v own="$(echo "${DOMAIN:-}" | tr 'A-Z' 'a-z')" '
        length($2) > 253 || $2 !~ /^([a-z0-9]([a-z0-9-]*[a-z0-9])?\.)+[a-z][a-z0-9-]*[a-z0-9]$/ { next }
        own != "" && ($2 == own || substr($2, length($2)-length(own)) == "." own) { next }
        !seen[$2]++' \
    | grep -Ev " .*($FLAGGED)" | grep -Ev " .*($PROXIES)" \
    | awk -v bad="$THROWAWAY" '$2 !~ bad'
}

# The name that was registered: shop.example.co.uk -> example.co.uk
registered_domain() {
  echo "$1" | awk -F. '{
    n = NF
    if (n >= 3 && length($n) == 2 && $(n-1) ~ /^(co|com|org|net|gov|edu|ac|or|ne|go|gob|nom)$/) print $(n-2) "." $(n-1) "." $n
    else print $(n-1) "." $n }'
}

same_site() { [ "$(registered_domain "$1")" = "$(registered_domain "$2")" ]; }

# Prints "ip domain score reasons" if the domain is genuinely hosted there and usable for REALITY.
verify() {
  ip=$1 domain=$2
  # Drops neighbours that present someone else's certificate, such as other REALITY servers.
  getent ahostsv4 "$domain" 2>/dev/null | awk '{print $1}' | grep -qxF "$ip" || return 0

  for attempt in 1 2 3; do
    # curl verifies the certificate here. X25519 is the key exchange REALITY needs.
    version=$(curl $CURL_OPTS -s -o /dev/null --http2 --tlsv1.3 --curves X25519 --connect-timeout 4 --max-time 8 \
      --resolve "$domain:443:$ip" -w '%{http_version}' "https://$domain/") || return 0
    [ "$version" = 2 ] || return 0
    [ "$attempt" = 3 ] || sleep 2
  done

  score=0 reasons=""
  page=$(mktemp -p "$WORK")
  result=$(curl $CURL_OPTS -s -L --max-redirs 4 --proto-redir =https,http --connect-timeout 4 --max-time 12 \
    --max-filesize 5000000 -o "$page" -w '%{http_code} %{url_effective}' "https://$domain/")
  code=${result%% *}
  host=$(echo "${result#* }" | sed 's|^[a-z]*://||; s|[/:?#].*||' | tr 'A-Z' 'a-z')
  if [ -n "$host" ] && ! same_site "$host" "$domain"; then rm -f "$page"; return 0; fi
  if [ "$code" = 200 ] && [ "$(wc -c < "$page")" -gt 500 ] && ! grep -qaE "$DEFAULT_PAGES" "$page"; then
    score=$((score + 15)) reasons="real website"
  else
    score=$((score - 15)) reasons="no real home page"
  fi
  rm -f "$page"

  if echo | timeout 8 openssl s_client -connect "$ip:443" -servername "$domain" 2>/dev/null \
      | openssl x509 -noout -subject -nameopt sep_multiline 2>/dev/null | grep -q '^ *O='; then
    score=$((score + 15)) reasons="$reasons, company certificate"
  fi
  if echo "$domain" | grep -Eq "$INSTITUTIONS"; then
    score=$((score + 15)) reasons="$reasons, public institution"
  fi
  echo "$ip $domain $score $reasons"
}

# Adds points for sites in the Tranco top 1 million: real visitors, so probably maintained. The most
# famous ones lose points instead, because censors can know where those are really hosted.
add_popularity() {
  if curl $CURL_OPTS -sfL --connect-timeout 5 --max-time 60 -o "$WORK/top.zip" https://tranco-list.eu/top-1m.csv.zip \
      && unzip -p "$WORK/top.zip" 2>/dev/null | tr -d '\r' > "$WORK/top.csv" && [ -s "$WORK/top.csv" ]; then :; else
    log "Popularity list unavailable, skipping it." >&2
    : > "$WORK/top.csv"
  fi
  while read -r ip domain score reasons; do
    rank=$(awk -F, -v d="$(registered_domain "$domain")" '$2 == d { print $1; exit }' "$WORK/top.csv")
    if [ -n "$rank" ]; then
      if [ "$rank" -le 10000 ]; then
        score=$((score - 20)) reasons="$reasons, very well known (rank $rank)"
      else
        score=$((score + 15)) reasons="$reasons, popularity rank $rank"
      fi
    fi
    echo "$ip $domain $score $reasons"
  done
  rm -f "$WORK/top.csv" "$WORK/top.zip"
}

# Adds points for long-registered domains. Under a year old sorts below everything else.
add_age() {
  this_year=$(date +%Y) today=$(date +%m%d)
  while read -r ip domain score reasons; do
    registered=$(curl $CURL_OPTS -sfL --retry 2 --retry-delay 3 --retry-all-errors --connect-timeout 5 --max-time 8 "https://rdap.org/domain/$(registered_domain "$domain")" </dev/null \
      | jq -r '[.events[]? | select(.eventAction == "registration") | .eventDate][0] // empty' 2>/dev/null | head -n1)
    case $registered in
      [12][0-9][0-9][0-9]-[01][0-9]-[0-3][0-9]*)
        age=$(echo "$registered" | awk -v y="$this_year" -v t="$today" '{ print y - substr($0,1,4) - (t < substr($0,6,2) substr($0,9,2)) }')
        if   [ "$age" -ge 10 ]; then score=$((score + 40))
        elif [ "$age" -ge 5 ];  then score=$((score + 30))
        elif [ "$age" -ge 2 ];  then score=$((score + 15))
        elif [ "$age" -ge 1 ];  then score=$((score + 5))
        else score=$((score - 100)); fi
        reasons="$reasons, registered ${registered%%-*}" ;;
      *) reasons="$reasons, age unknown" ;;
    esac
    echo "$ip $domain $score $reasons"
    sleep 1   # rdap.org limits the request rate
  done
}

# Highest score first; -s keeps the nearest-first order for equal scores.
by_score() { sort -s -k3,3nr; }

# With DOMAIN set, that domain becomes the camouflage and the address in every QR code, so nothing
# works until it points here. Better to stop now than to hand out connections that fail.
check_own_domain() {
  domain=$(echo "$DOMAIN" | tr 'A-Z' 'a-z')
  addresses=$(getent ahostsv4 "$domain" 2>/dev/null | awk '{print $1}' | sort -u | tr '\n' ' ')
  case " $addresses" in
    *" $public_ip "*) log "OK: $domain points to this server ($public_ip)."; return ;;
  esac
  log "=============================================================================="
  log "ERROR: $domain does not point to this server."
  log "  This server's address: $public_ip"
  log "  $domain points to: ${addresses:-nothing, it has no DNS A record}"
  log "Set the DNS A record of $domain to $public_ip, without a proxy or CDN in"
  log "between. DNS changes can take a while. Then run: docker compose up -d"
  log "To continue without your own domain, make DOMAIN empty in .env."
  log "=============================================================================="
  exit 1
}

main() {
  if [ "${1:-}" != "--force" ]; then
    if [ -f "$IDENTITY_FILE" ]; then log "Already set up, no scan needed."; return; fi
    if [ -z "${DOMAIN:-}" ] && [ -n "${SNI_DOMAIN:-}" ]; then log "SNI_DOMAIN is set to $SNI_DOMAIN, no scan needed."; return; fi
  fi

  public_ip=${PUBLIC_IP:-$(curl -4 -sf --max-time 10 https://api.ipify.org)}
  if ! echo "$public_ip" | grep -Eq '^([0-9]{1,3}\.){3}[0-9]{1,3}$'; then
    log "Could not determine the public IP address, skipping the scan."; return
  fi

  if [ "${1:-}" != "--force" ]; then
    if [ -n "${DOMAIN:-}" ]; then
      check_own_domain
      log "Using your own domain, no scan needed. You can start one in the portal."
      return
    fi
    if [ -f "$CANDIDATES_FILE" ]; then log "Already scanned, not scanning again."; return; fi
  fi

  log "Looking for camouflage websites near $public_ip. This takes a few minutes."
  "$SCAN_COMMAND" "$public_ip" > "$WORK/found"
  filter_names < "$WORK/found" | head -n "$MAX_VERIFY" > "$WORK/names"
  log "$(wc -l < "$WORK/found") servers found, $(wc -l < "$WORK/names") names to check."

  mkdir "$WORK/verified"
  n=0
  while read -r ip domain; do
    n=$((n + 1))
    verify "$ip" "$domain" > "$WORK/verified/$(printf %03d $n)" </dev/null &
    [ $((n % 10)) -ne 0 ] || wait
  done < "$WORK/names"
  wait
  cat "$WORK"/verified/* > "$WORK/usable" 2>/dev/null
  log "$(wc -l < "$WORK/usable") of them are usable."

  : > "$WORK/ranked"
  if [ -s "$WORK/usable" ]; then
    add_popularity < "$WORK/usable" | by_score | head -n "$MAX_AGE_LOOKUPS" | add_age | by_score \
      | head -n "$MAX_RESULTS" > "$WORK/ranked"
  fi
  awk '{ r = $4; for (i = 5; i <= NF; i++) r = r " " $i; print $2 "\t" $3 "\t" $1 "\t" r }' "$WORK/ranked" > "$WORK/out"
  if ! cat "$WORK/out" > "$CANDIDATES_FILE"; then log "Could not write $CANDIDATES_FILE."; return; fi
  chmod 644 "$CANDIDATES_FILE"

  if [ -s "$WORK/out" ]; then
    log "Best camouflage domains (score, reasons):"
    awk -F'\t' '{ printf "[scanner]   %-40s %4d  %s\n", $1, $2, $4 }' "$WORK/out"
  else
    log "No suitable website found nearby."
  fi
}

watch() {
  mkdir -p "$DATA_DIR/tls"
  # Never start scanning just because the container (re)started.
  cat "$REQUEST_FILE" > "$DONE_FILE" 2>/dev/null
  trap 'exit 0' TERM INT
  while :; do
    sleep 2 &
    wait $!
    request=$(cat "$REQUEST_FILE" 2>/dev/null)
    if [ -n "$request" ] && [ "$request" != "$(cat "$DONE_FILE" 2>/dev/null)" ]; then
      "$0" --force
      echo "$request" > "$DONE_FILE"
    fi
  done
}

if [ "${1:-}" = "--watch" ]; then watch; fi

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
main "$@"
exit 0
