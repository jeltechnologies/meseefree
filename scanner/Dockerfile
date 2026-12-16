# RealiTLScanner (MPL-2.0, https://github.com/XTLS/RealiTLScanner), built unmodified from a
# pinned commit so the binary we ship is reproducible.
FROM golang:1.26-alpine AS build
# v0.2.3
ARG SCANNER_COMMIT=e5e114747aa8c6dfa4b394a0782f241bf72bdce6
RUN apk add --no-cache git
WORKDIR /src
RUN git clone -q https://github.com/XTLS/RealiTLScanner . && git checkout -q "$SCANNER_COMMIT"
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /RealiTLScanner .

FROM alpine:3
RUN apk add --no-cache ca-certificates curl jq openssl
COPY --from=build /RealiTLScanner /usr/local/bin/RealiTLScanner
COPY --from=build /src/LICENSE /usr/share/licenses/RealiTLScanner/LICENSE
COPY find-sni.sh /find-sni.sh
RUN chmod +x /find-sni.sh
ENTRYPOINT ["/find-sni.sh"]
