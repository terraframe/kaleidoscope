#!/usr/bin/env bash
#
# Exports the SPN named graph from a Jena/Fuseki dataset as gzipped N-Quads,
# plus a manifest, for the LLM evaluation suite's in-memory test graph.
#
# Usage:
#   scripts/llm-eval/export-spn.sh [--sample [percent]] <dataset-url> [output-dir]
#
#   --sample     Write the suite's committed test sample, spn-sample.nq.gz,
#                instead of the full export, spn.nq.gz (git-ignored). Keeps
#                <percent> of land parcels (default 10) and reduces geometry to
#                points; see sample-spn.py. Needs python3.
#   dataset-url  The Fuseki dataset, e.g. http://localhost:3030/spn
#                (the same value as sparql.url, with or without a trailing /)
#   output-dir   Defaults to geo-ai-explorer-api/src/test/resources/llm-eval/data
#
# Environment:
#   GRAPH        Named graph to export (default https://spn.geoprism.net/spn)
#   CURL_OPTS    Extra curl options, e.g. "-u user:password"
#
set -euo pipefail

SAMPLE_PERCENT=""
if [[ "${1:-}" == "--sample" ]]; then
  shift
  SAMPLE_PERCENT=10
  if [[ "${1:-}" =~ ^[0-9]+(\.[0-9]+)?$ ]]; then
    SAMPLE_PERCENT="$1"
    shift
  fi
fi

if [[ $# -lt 1 ]]; then
  sed -n '2,22p' "$0" | sed 's/^# \{0,1\}//'
  exit 1
fi

DATASET_URL="${1%/}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT_DIR="${2:-$SCRIPT_DIR/../../geo-ai-explorer-api/src/test/resources/llm-eval/data}"
GRAPH="${GRAPH:-https://spn.geoprism.net/spn}"

NAME="spn"
[[ -n "$SAMPLE_PERCENT" ]] && NAME="spn-sample"

mkdir -p "$OUT_DIR"
TMP="$(mktemp)"
QUADS="$(mktemp)"
trap 'rm -f "$TMP" "$QUADS" "$QUADS.sampled"' EXIT

echo "Exporting <$GRAPH> from $DATASET_URL ..."

# Graph Store Protocol: fetch one named graph as N-Triples.
# shellcheck disable=SC2086
curl --fail --silent --show-error ${CURL_OPTS:-} \
  -H 'Accept: application/n-triples' \
  --get --data-urlencode "graph=$GRAPH" \
  "$DATASET_URL/data" -o "$TMP"

# N-Triples has one triple per line ending in " ."; add the graph name to
# turn each line into an N-Quad.
grep -v '^[[:space:]]*\(#.*\)\?$' "$TMP" \
  | sed -E "s|[[:space:]]*\.[[:space:]]*\$| <$GRAPH> .|" > "$QUADS"

SAMPLE_JSON=""
if [[ -n "$SAMPLE_PERCENT" ]]; then
  python3 -I "$SCRIPT_DIR/sample-spn.py" "$QUADS" "$QUADS.sampled" "$SAMPLE_PERCENT"
  mv "$QUADS.sampled" "$QUADS"
  SAMPLE_JSON="
  \"sample\": { \"landParcelPercent\": $SAMPLE_PERCENT, \"geometry\": \"first coordinate as a point\" },"
fi

# -n: no file name or time in the header, so an unchanged export gives an
# identical file.
gzip -9n < "$QUADS" > "$OUT_DIR/$NAME.nq.gz"

COUNT="$(gzip -dc "$OUT_DIR/$NAME.nq.gz" | wc -l | tr -d ' ')"
SHA="$(sha256sum "$OUT_DIR/$NAME.nq.gz" | cut -d' ' -f1)"
SIZE="$(du -h "$OUT_DIR/$NAME.nq.gz" | cut -f1)"

cat > "$OUT_DIR/$NAME.manifest.json" <<JSON
{
  "graph": "$GRAPH",
  "source": "$DATASET_URL",
  "exportedAt": "$(date -u +%Y-%m-%dT%H:%M:%SZ)",$SAMPLE_JSON
  "tripleCount": $COUNT,
  "sha256": "$SHA"
}
JSON

echo "Wrote $OUT_DIR/$NAME.nq.gz ($COUNT triples, $SIZE) and $NAME.manifest.json"

if [[ "$COUNT" -eq 0 ]]; then
  echo "WARNING: the export is empty. Check the dataset URL and graph name." >&2
  exit 2
fi
