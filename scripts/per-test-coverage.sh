#!/usr/bin/env bash
# Produces one JaCoCo XML report per test class of a Maven project, for confirmed test-to-method traceability.
# The project must use the jacoco-maven-plugin (prepare-agent + report bound to the test phase), like the sample.
# Usage: scripts/per-test-coverage.sh <maven-project-dir> <output-dir>
# Then import:  curl -X POST localhost:8080/api/repositories/<id>/coverage -H 'Content-Type: application/json' \
#                    -d '{"path":"<output-dir>"}'
set -euo pipefail
PROJECT="$(cd "$1" && pwd)"
OUT="$(mkdir -p "$2" && cd "$2" && pwd)"
cd "$PROJECT"
mapfile -t TESTS < <(find . -path '*/src/test/java/*' -name '*Test.java' -o -path '*/src/test/java/*' -name '*Tests.java' | sort)
for f in "${TESTS[@]}"; do
  cls="$(echo "$f" | sed -E 's#^.*/src/test/java/##; s#\.java$##; s#/#.#g')"
  simple="${cls##*.}"
  echo "-> $cls"
  rm -f target/jacoco.exec
  mvn -q -B test -Dtest="$simple" -Dsurefire.failIfNoSpecifiedTests=false >/dev/null
  cp target/site/jacoco/jacoco.xml "$OUT/$cls.xml"
done
echo "Wrote ${#TESTS[@]} per-test reports to $OUT"
