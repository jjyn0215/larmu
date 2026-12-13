#!/usr/bin/env bash
# Caddy for e2e/caddy.spec.ts (the deploy Caddyfile's headers on the built app): the release deploy/compose.yaml pins, at
# /tmp/caddy (LARMU_CADDY). The archive's hash is pinned here (W13 review M2), not read from the download next to it. The
# release's checksums file is checked as well: Caddy signs it keyless with Sigstore from its own release workflow, so cosign
# (itself pinned by hash) verifies that signature and the pinned hash must be the one it lists.
set -euo pipefail
CADDY_SHA512=626682d623ca04356ab3c9a93a82386cfde6d8243b11f2d0eea9e97ba630c7ada62373401e96b72c6690c98ae8dd004d61fafe477f5249690d5cb251ebbfd2d9
COSIGN_SHA256=c3b4f5410e608af03a5eb0aaac84a4313d8da131248e08ff1759ac70c79d1644
caddy=https://github.com/caddyserver/caddy/releases/download/v2.10.0
mkdir -p /tmp/caddy-dl && cd /tmp/caddy-dl
curl -fsSL -o cosign https://github.com/sigstore/cosign/releases/download/v2.6.5/cosign-linux-amd64
echo "$COSIGN_SHA256  cosign" | sha256sum -c -
chmod +x cosign
for f in caddy_2.10.0_linux_amd64.tar.gz caddy_2.10.0_checksums.txt caddy_2.10.0_checksums.txt.pem caddy_2.10.0_checksums.txt.sig; do
  curl -fsSL -o "$f" "$caddy/$f"
done
./cosign verify-blob --certificate caddy_2.10.0_checksums.txt.pem --signature caddy_2.10.0_checksums.txt.sig \
  --certificate-identity https://github.com/caddyserver/caddy/.github/workflows/release.yml@refs/tags/v2.10.0 \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com caddy_2.10.0_checksums.txt
grep -qx "$CADDY_SHA512  caddy_2.10.0_linux_amd64.tar.gz" caddy_2.10.0_checksums.txt
echo "$CADDY_SHA512  caddy_2.10.0_linux_amd64.tar.gz" | sha512sum -c -
tar -xzf caddy_2.10.0_linux_amd64.tar.gz -C /tmp caddy
/tmp/caddy version
