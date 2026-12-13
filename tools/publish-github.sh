#!/usr/bin/env bash
# Publishes master to the public GitHub repository's main (github.com/jjyn0215/larmu), only when the user asks. Kept for its
# name: tools/push-branch.sh --main does it (filtered and checked there; work branches: tools/push-branch.sh <branch>).
# No arguments are passed on: replacing main's history (--rewrite-main) is asked for by name, on push-branch.sh itself.
[ $# -eq 0 ] || { echo "publish-github.sh takes no arguments (see tools/push-branch.sh)" >&2; exit 2; }
exec "$(dirname "$0")/push-branch.sh" --main
