#!/usr/bin/env bash
# G8: puts a CI run's arm64 Go image and the data rehearsal scripts on the A1 VM, from the LXC (deploy/README "G8 운영 데이터
# 리허설"): deploy/rehearsal/send-go-image.sh [--image-only] <CI run id>
# --image-only (the switch, deploy/README "Go 서버 전환 런북"): steps 1 and 2 only, then it prints the tag and the VM's image ID
# for deploy/release/prepare-go.sh.
#   1. downloads the run's artifact server-go-image-arm64 (the image job saves it after the Go smoke) into a new temp dir and
#      checks its sha256, tag and image ID
#   2. `docker load`s it on the VM over ssh (nothing is built there) and checks the loaded ID and architecture. The ID
#      depends on the image store: the classic one (CI's runner) reports the config digest, the containerd one (the VM's,
#      Docker 29) the manifest digest; so the manifest in the tar is checked first (its sha256 is the digest index.json
#      names for the tag, and its config is the artifact's image-id), and either digest is accepted.
#   3. copies data-rehearsal.sh and compare_reads.py to ~/letsalarm/rehearsal/<sha12>/ on the VM
# It changes nothing else on the VM: no compose, no container, no .env. Prints the command to run there.
set -Eeuo pipefail
umask 077

image_only=0
if [ "${1:-}" = --image-only ]; then image_only=1; shift; fi
run_id=${1:?usage: send-go-image.sh [--image-only] <CI run id>}
[[ $run_id =~ ^[0-9]{1,20}$ ]] || { echo "the run id is a number" >&2; exit 2; }
repo=${REHEARSAL_REPO:-jjyn0215/larmu}
vm=${REHEARSAL_VM:-ubuntu@100.89.229.73}
here=$(cd "$(dirname "$0")" && pwd)
ssh_vm() { ssh -o BatchMode=yes -o ConnectTimeout=15 "$vm" "$@"; }

dl=$(mktemp -d)
trap 'rm -rf -- "$dl"' EXIT
gh run download "$run_id" -R "$repo" -n server-go-image-arm64 -D "$dl"
(cd "$dl" && sha256sum -c image.tar.gz.sha256 >/dev/null) || { echo "image.tar.gz: sha256 mismatch" >&2; exit 1; }
tag=$(tr -d '\n' < "$dl/image-tag")
id=$(tr -d '\n' < "$dl/image-id")
[[ $tag =~ ^letsalarm-server-go:[0-9a-f]{12}$ ]] || { echo "unexpected image tag" >&2; exit 1; }
[[ $id =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "unexpected image ID" >&2; exit 1; }
sha=${tag#letsalarm-server-go:}
echo "artifact of run $run_id: $tag (${id:7:12}), $(du -h "$dl/image.tar.gz" | cut -f1)"
# The tag's manifest in the tar: index.json names it, its bytes hash to that digest, its config is image-id.
mkdir "$dl/x"
tar -xzf "$dl/image.tar.gz" -C "$dl/x" index.json
manifest=$(python3 -I - "$dl/x/index.json" "docker.io/library/$tag" <<'EOF'
import json, sys
found = [m['digest'] for m in json.load(open(sys.argv[1]))['manifests']
         if m.get('annotations', {}).get('io.containerd.image.name') == sys.argv[2]]
if len(found) != 1:
    sys.exit('index.json: want one manifest for the tag, found %d' % len(found))
print(found[0])
EOF
)
[[ $manifest =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "unexpected manifest digest" >&2; exit 1; }
tar -xzf "$dl/image.tar.gz" -C "$dl/x" "blobs/sha256/${manifest#sha256:}"
[ "sha256:$(sha256sum < "$dl/x/blobs/sha256/${manifest#sha256:}" | cut -c1-64)" = "$manifest" ] \
  || { echo "the manifest blob does not hash to its digest" >&2; exit 1; }
config=$(python3 -I -c 'import json, sys; print(json.load(open(sys.argv[1]))["config"]["digest"])' "$dl/x/blobs/sha256/${manifest#sha256:}")
[ "$config" = "$id" ] || { echo "the manifest's config is not the artifact's image-id" >&2; exit 1; }
echo "manifest ${manifest:7:12} -> config ${id:7:12}"

ssh_vm docker load < "$dl/image.tar.gz"
loaded=$(ssh_vm docker image inspect -f "'{{.Id}} {{.Architecture}}'" "$tag")
case $loaded in
  "$id arm64" | "$manifest arm64") vm_id=${loaded% arm64} ;;
  *) echo "the VM loaded '$loaded', want '$id arm64' or '$manifest arm64'" >&2; exit 1 ;;
esac
echo "loaded on the VM: $tag ${vm_id:7:12} arm64 (the VM's image ID)"
if [ "$image_only" = 1 ]; then
  echo "for prepare-go.sh: $tag $vm_id"
  exit 0
fi

dest="letsalarm/rehearsal/$sha"
tar -C "$here" -cf - data-rehearsal.sh compare_reads.py | ssh_vm "mkdir -p ~/$dest && tar -C ~/$dest -xf - && chmod 0700 ~/$dest/data-rehearsal.sh"
echo "scripts in ~/$dest on the VM; run there:"
echo "  ~/$dest/data-rehearsal.sh $tag $vm_id"
