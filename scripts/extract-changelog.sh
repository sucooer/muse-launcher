#!/usr/bin/env bash
# Print the CHANGELOG.md section for one version (without its heading).
# Usage: extract-changelog.sh 1.8.2
# Fails when the section is missing or empty, so a Release is never
# published with blank notes.
set -euo pipefail

VERSION=${1:?usage: extract-changelog.sh <version>}
CHANGELOG=${2:-CHANGELOG.md}
VERSION_RE=${VERSION//./\\.}

NOTES=$(awk -v ver="$VERSION_RE" '
  $0 ~ "^## v" ver "([[:space:]]|$)" { in_section = 1; next }
  in_section && /^## / { exit }
  in_section { print }
' "$CHANGELOG")

if ! printf '%s' "$NOTES" | grep -q '[^[:space:]]'; then
  echo "::error::CHANGELOG.md has no non-empty section for v$VERSION; write it before tagging." >&2
  exit 1
fi

# Drop leading/trailing blank lines.
printf '%s\n' "$NOTES" | awk 'NF { found = 1 } found { lines[++n] = $0 }
  END { while (n > 0 && lines[n] ~ /^[[:space:]]*$/) n--; for (i = 1; i <= n; i++) print lines[i] }'
