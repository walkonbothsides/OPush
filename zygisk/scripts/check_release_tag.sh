#!/usr/bin/env bash

set -euo pipefail

PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TAG="${1:-${CI_COMMIT_TAG:-}}"

if [[ -z "$TAG" ]]; then
    echo "Release tag is required." >&2
    exit 1
fi

python3 "$PROJECT_ROOT/scripts/release_metadata.py" check-source "$TAG"
