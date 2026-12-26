#!/bin/sh
# Installs the Delta Chat RPC server from the senyap fork's release.
#
# The published 2.69.0 wheel is upstream's build. senyap (chatmail/core) builds
# its own static musl linux-x64 server and publishes it as a release asset; the
# hash below is the one that asset carries, so a changed binary cannot arrive
# unnoticed. Installs into the directory given as the first argument, bin/ by
# default.
set -eu
DEST="${1:-bin}"
TAG="rpc-server-musl-20261124-1232"
URL="https://github.com/irvan-putra/senyap/releases/download/$TAG/deltachat-rpc-server"
SHA256="68f683d158dd07ef8bb3be4c07f4796b33e7a08081881847c04952cf8a824bb8"

mkdir -p "$DEST"
TMP=$(mktemp)
trap 'rm -f "$TMP"' EXIT
curl -fsSL "$URL" -o "$TMP"
echo "$SHA256  $TMP" | sha256sum -c -
chmod 755 "$TMP"
mv "$TMP" "$DEST/deltachat-rpc-server"
trap - EXIT
echo "installed $DEST/deltachat-rpc-server from senyap $TAG ($(wc -c < "$DEST/deltachat-rpc-server") bytes)"
