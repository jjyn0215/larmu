#!/usr/bin/env bash
# G8: puts a CI run's arm64 Go image and the data rehearsal scripts on the A1 VM, from the LXC (deploy/README "G8 운영 데이터
# 리허설"): deploy/rehearsal/send-go-image.sh <CI run id>
#   1. downloads the run's artifact server-go-image-arm64 (the image job saves it after the Go smoke) into a new temp dir and
#      checks its sha256, tag and image ID
#   2. `docker load`s it on the VM over ssh (nothing is built there) and checks the loaded ID and architecture
#   3. copies data-rehearsal.sh and compare_reads.py to ~/letsalarm/rehearsal/<sha12>/ on the VM
# It changes nothing else on the VM: no compose, no container, no .env. Prints the command to run there.
set -Eeuo pipefail
umask 077

run_id=${1:?usage: send-go-image.sh <CI run id>}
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

ssh_vm docker load < "$dl/image.tar.gz"
loaded=$(ssh_vm docker image inspect -f "'{{.Id}} {{.Architecture}}'" "$tag")
[ "$loaded" = "$id arm64" ] || { echo "the VM loaded '$loaded', want '$id arm64'" >&2; exit 1; }
echo "loaded on the VM: $tag ${id:7:12} arm64"

dest="letsalarm/rehearsal/$sha"
tar -C "$here" -cf - data-rehearsal.sh compare_reads.py | ssh_vm "mkdir -p ~/$dest && tar -C ~/$dest -xf - && chmod 0700 ~/$dest/data-rehearsal.sh"
echo "scripts in ~/$dest on the VM; run there:"
echo "  ~/$dest/data-rehearsal.sh $tag $id"
