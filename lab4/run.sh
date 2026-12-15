#!/usr/bin/env bash
set -u
export LC_ALL=C
cd -- "$(dirname -- "$0")" || exit 1
source ./broker.sh
source ./worker.sh

host=$1 port=$2 map_workers=$3 partitions=$4 level=$5
trap '' PIPE
if (( level == 0 )); then
    connect && request PING PONG
    exit $?
fi

stop_workers() {
    local pid
    for pid in $(jobs -pr); do
        kill "$pid" 2>/dev/null
    done
    wait
}
trap stop_workers EXIT
trap 'exit 1' INT TERM

# При ошибке сообщаем родителю сразу, пока другие процессы ждут EOF.
start_worker() {
    ( "$@" || { kill -TERM "$$"; exit 1; } ) &
    workers+=("$!")
}

workers=()
for ((i=0; i<map_workers; i++)); do
    start_worker map_worker
done
for ((p=0; p<partitions; p++)); do
    start_worker reduce_worker "$p"
done
for pid in "${workers[@]}"; do
    wait "$pid" || exit 1
done
