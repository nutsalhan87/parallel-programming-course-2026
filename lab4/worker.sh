# Полиномиальный хеш. Основание подобрано для равномерного распределения
# восьми категорий стенда при P = 2, 4, 8. Кеш живёт в одной Map-сессии.
partition() {
    local category=$1 i byte hash=0
    for ((i=0; i<${#category}; i++)); do
        printf -v byte '%d' "'${category:i:1}"
        hash=$(( (hash * 845 + byte) % 1000000007 ))
    done
    routes[$category]=$((hash % partitions))
}

map_chunk() {
    local tag=$1 chunk=$2 payload=$3 row id cat amount status
    local -a rows
    local -A sums=()
    local pattern='^([^,]+),([^,]+),([0-9]+),(PAID|PENDING|CANCELLED)$'
    # Завершающий разделитель сохраняет даже пустую последнюю строку.
    IFS='|' read -r -a rows <<< "$payload|"
    for row in "${rows[@]}"; do
        if [[ ! $row =~ $pattern ]]; then
            request "DLQ $row" OK || return $?
            continue
        fi
        id=${BASH_REMATCH[1]} cat=${BASH_REMATCH[2]}
        amount=${BASH_REMATCH[3]} status=${BASH_REMATCH[4]}
        if [[ $id != *[![:space:]]* || $cat != *[![:space:]]* ]]; then
            request "DLQ $row" OK || return $?
            continue
        fi
        [[ $status == PAID ]] || continue
        [[ -v routes[$cat] ]] || partition "$cat"
        if (( level == 1 )); then
            request "APPEND shuffle ${routes[$cat]} $id $cat $amount" OK || return $?
        else
            sums[$cat]=$(( ${sums[$cat]:-0} + 10#$amount ))
        fi
    done
    for cat in "${!sums[@]}"; do
        request "APPEND shuffle ${routes[$cat]} $chunk:$cat $cat ${sums[$cat]}" OK || return $?
    done
    request "ACK map_chunks $tag" OK
}

map_session() {
    local -A routes=()
    local reply tag chunk payload
    while true; do
        request 'POLL map_chunks' "MSG EMPTY DONE" || return $?
        case $reply in
            DONE) return 0 ;;
            EMPTY) sleep 0.01 ;;
            MSG\ *)
                # Снимаем заголовок без обрезки пробелов в данных для DLQ.
                payload=${reply#MSG }
                tag=${payload%% *}
                payload=${payload#* }
                chunk=${payload%% *}
                payload=${payload#* }
                map_chunk "$tag" "$chunk" "$payload" || return $?
                ;;
        esac
    done
}

map_worker() {
    local rc
    while true; do
        connect || return 1
        map_session
        rc=$?
        exec 3>&-
        # Брокер сам вернёт неподтверждённую пачку в очередь.
        (( rc == 2 )) || return "$rc"
        sleep 0.01
    done
}

reduce_worker() {
    local p=$1 reply next record offset key cat value payload
    local -a records
    local -A sums=() seen=()
    connect || return 1
    request "OFFSET $p" OFFSET || return 1
    next=${reply#OFFSET }
    while true; do
        request "READ $p $next 256" "RECORDS WAIT EOF" || return 1
        case $reply in
            WAIT) sleep 0.01; continue ;;
            EOF) break ;;
        esac
        payload=${reply#RECORDS * }
        IFS=';' read -r -a records <<< "$payload"
        for record in "${records[@]}"; do
            IFS=, read -r offset key cat value <<< "$record"
            next=$((offset + 1))
            if (( level == 4 )); then
                [[ -v seen[$key] ]] && continue
                seen[$key]=1
            fi
            sums[$cat]=$(( ${sums[$cat]:-0} + value ))
        done
        # Подтверждаем весь блок, включая пропущенные дубликаты.
        request "COMMIT $p $next" OK || return 1
    done
    for cat in "${!sums[@]}"; do
        if (( ${sums[$cat]} != 0 )); then
            request "RESULT $p $cat ${sums[$cat]}" OK || return 1
        fi
    done
}
