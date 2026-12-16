# Один сокет на процесс. Ответ сохраняется в reply без запуска подоболочки.
connect() {
    exec 3<>"/dev/tcp/$host/$port"
}

# Код 2 означает обрыв связи, 1 — ошибку протокола.
request() {
    printf '%s\n' "$1" >&3 || return 2
    IFS= read -r reply <&3 || return 2
    if [[ " $2 " != *" ${reply%% *} "* ]]; then
        printf 'Ошибка при %s, ответ брокера: %s\n' "${1%% *}" "$reply" >&2
        return 1
    fi
}
