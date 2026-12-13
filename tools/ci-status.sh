#!/bin/sh
# Waits for a pushed branch's GitHub Actions runs and summarizes them (tools/ci_status.py: usage, exit codes).
exec python3 -I "$(dirname "$0")/ci_status.py" "$@"
