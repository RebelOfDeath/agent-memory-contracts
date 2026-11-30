#!/usr/bin/env bash
# Regenerates every artifact result reported in the paper and compares it with expected/.
#
#   1. runs the unit tests of the contract library,
#   2. regenerates the certificates, PRISM models, and property files of the booking case study,
#   3. compares them with the files in expected/,
#   4. model-checks the exported models with Storm and compares the results with expected/.
#
# Storm is taken from the container image $STORM_IMAGE (default: movesrwth/storm:1.13.0).
# Set STORM_CMD to use a local installation instead, for example STORM_CMD=storm.
# Requires a JDK between 17 and 24 on the PATH or in JAVA_HOME.
set -euo pipefail
cd "$(dirname "$0")"

OUT=out
STORM_IMAGE="${STORM_IMAGE:-movesrwth/storm:1.13.0}"
MODELS="booking-skeleton booking-regular"
status=0

echo "[1/4] Unit tests"
./gradlew --console=plain -q :core:test

echo "[2/4] Certificates and PRISM export"
rm -rf "$OUT"
./gradlew --console=plain -q :replication:run --args="$OUT"

echo "[3/4] Comparing generated files with expected/"
for expected in expected/*.certificate.txt expected/*.prism expected/*.props; do
    name="$(basename "$expected")"
    if diff -u "$expected" "$OUT/$name" > "$OUT/$name.diff"; then
        echo "  ok    $name"
        rm -f "$OUT/$name.diff"
    else
        echo "  DIFF  $name (see $OUT/$name.diff)"
        status=1
    fi
done

echo "[4/4] Model checking with Storm"
run_storm() {
    if [ -n "${STORM_CMD:-}" ]; then
        (cd "$OUT" && $STORM_CMD --prism "$1.prism" --prop "$1.props" --engine sparse)
    else
        docker run --rm -v "$PWD/$OUT":/data -w /data "$STORM_IMAGE" \
            storm --prism "$1.prism" --prop "$1.props" --engine sparse
    fi
}
if [ -z "${STORM_CMD:-}" ] && ! docker info > /dev/null 2>&1; then
    echo "  SKIPPED: Docker is not available and STORM_CMD is not set."
    echo "  The generated models are in $OUT/; see README.md for the Storm command."
    [ "$status" -eq 0 ] && status=2
else
    for model in $MODELS; do
        # Keep the model size and the query results; drop timings, banners, and
        # version-specific suffixes of the result line.
        run_storm "$model" 2>&1 \
            | grep -E '^(States|Transitions|Choices):|^Model checking property|^Result' \
            | sed -E 's/[[:space:]]+/ /g; s/ +$//' \
            | sed -E 's/^Result \(for initial states\): ([0-9]+(\.[0-9]+)?).*$/Result: \1/' \
            > "$OUT/$model.storm.txt" || true
        if diff -u "expected/$model.storm.txt" "$OUT/$model.storm.txt" > "$OUT/$model.storm.diff"; then
            echo "  ok    $model.storm.txt"
            rm -f "$OUT/$model.storm.diff"
        else
            echo "  DIFF  $model.storm.txt (see $OUT/$model.storm.diff)"
            status=1
        fi
    done
fi

case "$status" in
    0) echo "All results match expected/." ;;
    2) echo "Generated files match expected/; model checking was skipped." ;;
    *) echo "Some results differ from expected/." ;;
esac
exit "$status"
