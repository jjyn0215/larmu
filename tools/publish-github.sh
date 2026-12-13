#!/usr/bin/env bash
# Publishes master to the public GitHub repository's main (github.com/jjyn0215/larmu) without presentation/, only when the user
# asks. Kept for its name: tools/push-branch.sh --main does it (work branches: tools/push-branch.sh <branch>).
exec "$(dirname "$0")/push-branch.sh" --main "$@"
