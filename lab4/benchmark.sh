#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C
cd -- "$(dirname -- "$0")"

measure() {
    local level=$1 p=$2 trial=$3 start output elapsed
    start=${EPOCHREALTIME/./}
    output=$(python3 harness.py --level "$level" --map-workers "$p" \
        --partitions "$p" --seed 404 --cmd ./run.sh)
    elapsed=$(( (${EPOCHREALTIME/./} - start) / 1000 ))
    [[ $output =~ shuffle=([0-9]+) ]]
    printf '%d\t%d\t%d\t%d\t%d\n' "$level" "$p" "$trial" "$elapsed" "${BASH_REMATCH[1]}"
}

{
    printf 'level\tP\ttrial\tms\tshuffle\n'
    for p in 1 2 4 8; do
        for trial in 1 2 3; do
            for level in 1 2; do
                measure "$level" "$p" "$trial"
            done
        done
    done
    measure 4 4 1
} | tee measurements.tsv

LC_ALL=C.UTF-8 gnuplot plots.gp
