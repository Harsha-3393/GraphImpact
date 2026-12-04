#!/usr/bin/env bash
# Full verification on your machine: backend build + unit & integration tests (in-process Neo4j, no Docker),
# frontend build, and the sample repository.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
echo "== Backend: mvn verify (unit + integration tests) =="
(cd "$HERE/backend" && mvn -B verify)
echo "== Frontend: npm ci && npm run build =="
(cd "$HERE/frontend" && npm ci && npm run build)
echo "== Sample repository =="
if [ ! -d "$HERE/sample-repo/shopapp" ]; then "$HERE/scripts/create-sample-repo.sh"; fi
echo "All checks passed."
