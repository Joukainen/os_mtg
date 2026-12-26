#!/usr/bin/env bash
# What the owner of the game server sometimes has to do. install.sh makes it available as "osswe". Run it with sudo:
#   osswe new-password <player name>   makes a code that lets the player choose a new password
#   osswe status                       tells whether somebody is playing, and how much the server has been used
#   osswe reports                      lists the problems players have reported
#   osswe report <name of the report>  shows one of them, with the game it is about
#   osswe matches                      lists the records of the latest games
#   osswe match <game>                 checks one of them, and shows everything that happened, also the hidden cards
#   osswe match-lines <game>           shows the exact text that the receipts of the players are made from
#   osswe training-games > <file>      packs the games that are kept for the training robot into a tar file
set -euo pipefail
umask 077
cd /

data=/var/lib/osswe
hours=48

fail() { echo "osswe: $*" >&2; exit 1; }
as_osswe() { runuser -u osswe -- "$@"; }
records() { as_osswe env OS_SWE_DATA_DIR="$data" /opt/osswe/java/bin/java -Xmx256m -jar /opt/osswe/osswe.jar match-log "$@"; }
sql() { as_osswe sqlite3 -bail "$data/accounts.db" ".timeout 10000" "$1"; }

[[ $EUID -eq 0 ]] || fail "run this with sudo"

case "${1:-}" in
    new-password)
        [[ $# -eq 2 && -n $2 ]] || fail "usage: osswe new-password <player name>"
        [[ $2 != *$'\n'* ]] || fail "this is not a player name"
        name=${2//\'/\'\'}
        key=$(sql "SELECT name_key FROM account WHERE name = '$name'")
        [[ -n $key ]] || fail "there is no player called '$2'. Write the name exactly as in the game"
        code=$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')
        [[ ${#code} -eq 32 ]] || fail "could not make a code"
        hash=$(printf %s "$code" | sha256sum | cut -d ' ' -f 1)
        # Only the hash is stored, so a copy of the database does not reveal the code.
        sql "INSERT OR REPLACE INTO password_reset (name_key, code_hash, valid_until)
             VALUES ('${key//\'/\'\'}', '$hash', CAST(strftime('%s', 'now') AS INTEGER) + $((hours * 3600)))"
        echo "Code for $2: $code"
        echo "It can be used once in the next $hours hours, with \"I have a code for a new password\" on the login page."
        echo "Be sure that you are talking to the player. Whoever has the code can take over the account."
        ;;
    status)
        [[ $# -eq 1 ]] || fail "usage: osswe status"
        now=$(sql "SELECT CASE WHEN CAST(strftime('%s', 'now') AS INTEGER) - counted_at > 120 THEN 'The game server has not answered for more than two minutes.'
                              ELSE 'Online now: ' || online || '   Games being played: ' || games || '   Drafts: ' || drafts END FROM usage_now")
        echo "${now:-Nothing has been counted yet. Try again in a minute.}"
        echo "Accounts: $(sql "SELECT count(*) FROM account")   New in the last 7 days: $(sql "SELECT count(*) FROM account WHERE created_at >= datetime('now', '-7 days')")"
        echo
        printf '%-12s %8s %16s %8s\n' "Day (UTC)" Players "Most at once" Games
        sql "SELECT day, players, most_online, games FROM usage_day WHERE day > date('now', '-30 days') ORDER BY day DESC" \
            | while IFS='|' read -r day players most games; do printf '%-12s %8s %16s %8s\n' "$day" "$players" "$most" "$games"; done
        ;;
    reports)
        [[ $# -eq 1 ]] || fail "usage: osswe reports"
        found=
        for file in "$data"/reports/*.json; do
            [[ -f $file ]] || continue
            found=yes
            # Control characters are taken out, so that a report cannot change what the terminal shows.
            printf '%s  %s\n' "$(basename "$file" .json)" "$(as_osswe sqlite3 :memory: "SELECT json_extract(CAST(readfile('$file') AS TEXT), '\$.player') || ': ' || substr(json_extract(CAST(readfile('$file') AS TEXT), '\$.text'), 1, 100)" | tr -d '\000-\037\177')"
        done
        [[ -n $found ]] || echo "Nobody has reported a problem."
        ;;
    report)
        [[ $# -eq 2 && $2 =~ ^[0-9a-f-]+$ && -f $data/reports/$2.json ]] || fail "usage: osswe report <name from 'osswe reports'>"
        tr -d '\000-\010\013-\037\177' < "$data/reports/$2.json"
        echo
        ;;
    matches)
        [[ $# -eq 1 ]] || fail "usage: osswe matches"
        records list
        ;;
    match | match-lines)
        [[ $# -eq 2 && $2 =~ ^[0-9a-f-]+$ ]] || fail "usage: osswe $1 <game from 'osswe matches'>"
        if [[ $1 == match ]]; then records show "$2"; else records raw "$2"; fi
        ;;
    training-games)
        [[ $# -eq 1 ]] || fail "usage: osswe training-games > <file>"
        [[ -d $data/training ]] || fail "no games are kept yet"
        [[ ! -t 1 ]] || fail "send this to a file: osswe training-games > games.tar"
        as_osswe tar -C "$data" -cf - training
        ;;
    *) fail "usage: osswe new-password <player name> | status | reports | report <name> | matches | match <game> | match-lines <game> | training-games" ;;
esac
