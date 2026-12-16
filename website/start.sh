#!/bin/sh
# Serves a small website on the operator's own DOMAIN, so that domain can be the REALITY camouflage.
# Only xray connects to it; visitors arrive through xray on port 443.
set -eu

DOMAIN=$(echo "${DOMAIN:-}" | tr 'A-Z' 'a-z')
RUN=/run/website
# Let's Encrypt certificate, obtained and renewed by the portal.
CERT=/tls/active.crt
KEY=/tls/active.key

if [ -z "$DOMAIN" ]; then
  echo "No DOMAIN set in .env, so there is no website to serve."
  exec sleep infinity
fi

mkdir -p "$RUN"
if [ -f /custom/index.html ]; then
  ln -sfn /custom "$RUN/html"
  echo "Serving your own pages from data/website on $DOMAIN."
else
  ln -sfn /usr/share/nginx/html "$RUN/html"
  echo "Serving the default welcome page on $DOMAIN."
fi

# Until the portal has a certificate for DOMAIN, use a self-signed one that at least carries the
# right name. The portal's own self-signed certificate would give away what this server is.
install_certificate() {
  if openssl x509 -in "$CERT" -noout -checkhost "$DOMAIN" 2>/dev/null | grep -q 'does match' \
      && [ "$(openssl x509 -in "$CERT" -noout -pubkey)" = "$(openssl pkey -in "$KEY" -pubout 2>/dev/null)" ]; then
    cat "$CERT" > "$RUN/site.crt"
    (umask 077; cat "$KEY" > "$RUN/site.key")
    echo "Using the certificate for $DOMAIN."
  elif [ ! -f "$RUN/site.crt" ]; then
    (umask 077; openssl req -x509 -newkey rsa:2048 -sha256 -days 90 -nodes -keyout "$RUN/site.key" \
      -out "$RUN/site.crt" -subj "/CN=$DOMAIN" -addext "subjectAltName=DNS:$DOMAIN" 2>/dev/null)
    echo "No trusted certificate for $DOMAIN yet, using a temporary self-signed one."
  fi
}

fingerprint() { cat "$CERT" "$KEY" 2>/dev/null | md5sum; }

current=$(fingerprint)
install_certificate
nginx -g 'daemon off;' &
pid=$!
trap 'kill -QUIT $pid; wait $pid; exit 0' TERM INT

while kill -0 $pid 2>/dev/null; do
  sleep 10 &
  wait $! || true
  new=$(fingerprint)
  if [ "$new" != "$current" ]; then
    current=$new
    install_certificate
    nginx -t -q && nginx -s reload
  fi
done
wait $pid
