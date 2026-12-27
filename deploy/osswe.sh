#!/usr/bin/env bash
# What the owner of the game server sometimes has to do. install.sh makes it available as "osswe". Run it with sudo:
#   osswe new-password <player name>   makes a code that lets the player choose a new password
#   osswe status                       tells whether somebody is playing, and how much the server has been used
#   osswe reports                      lists the problems players have reported
#   osswe report <name of the report>  shows one of them, with the game it is about
#   osswe matches                      lists the records of the latest games
#   osswe match <game>                 checks one of them, and shows everything that happened, also the hidden cards
#   osswe match-lines <game>           shows the exact text that the receipts of the players are made from
#   osswe mail                         lets the server send codes with agentmail.to. It asks for the inbox and the key
#   osswe drive                        sends traces and the records of the games to your Google Drive. It asks for the address
#   osswe drive-off                    stops that
#   osswe only-cloudflare on|off       lets the firewall take web visitors from Cloudflare only
#   osswe start-over                   removes all accounts and games, but not the problem reports. It asks first, and keeps a copy for 14 days
#   osswe developer-code <name>        makes the code that is needed to take the name of somebody who builds the game
#   osswe training-games > <file>      packs the games that are kept for the training robot into a tar file
set -euo pipefail
umask 077
cd /

data=/var/lib/osswe
hours=48

fail() { echo "osswe: $*" >&2; exit 1; }
as_osswe() { runuser -u osswe -- "$@"; }
records() { as_osswe env OS_SWE_DATA_DIR="$data" /opt/osswe/java/bin/java -Xmx256m -jar /opt/osswe/osswe.jar match-log "$@"; }
sql() { as_osswe sqlite3 -batch -init /dev/null -bail "$data/accounts.db" ".timeout 10000" "$1"; }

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
            printf '%s  %s\n' "$(basename "$file" .json)" "$(as_osswe sqlite3 -batch -init /dev/null :memory: "SELECT json_extract(CAST(readfile('$file') AS TEXT), '\$.player') || ': ' || substr(json_extract(CAST(readfile('$file') AS TEXT), '\$.text'), 1, 100)" | tr -d '\000-\037\177')"
        done
        [[ -n $found ]] || echo "Nobody has reported a problem."
        ;;
    report)
        [[ $# -eq 2 && $2 =~ ^[0-9a-f-]+$ ]] && as_osswe test -f "$data/reports/$2.json" || fail "usage: osswe report <name from 'osswe reports'>"
        # Read as the game server, which cannot read more than its own files.
        as_osswe cat -- "$data/reports/$2.json" | tr -d '\000-\010\013-\037\177'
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
    mail)
        [[ $# -eq 1 ]] || fail "usage: osswe mail"
        read -rp "The address of the inbox at AgentMail: " inbox
        [[ $inbox =~ ^[A-Za-z0-9._-]+@[A-Za-z0-9.-]+$ ]] || fail "this is not the address of an inbox. Nothing has changed"
        read -rsp "The key (it is not shown while you paste it): " key
        echo
        [[ $key =~ ^[A-Za-z0-9_.-]{16,300}$ ]] || fail "this is not a key. Nothing has changed"
        printf 'OS_SWE_MAIL_INBOX=%s\nOS_SWE_MAIL_KEY=%s\n' "$inbox" "$key" > /etc/osswe-mail.env
        if systemctl is-active -q osswe.service; then systemctl restart osswe.service; echo "Kept, and the game server has started again."; else echo "Kept. The game server is not running."; fi
        ;;
    drive)
        [[ $# -eq 1 ]] || fail "usage: osswe drive"
        read -rp "The address of the web app in Google: " address
        [[ $address =~ ^https://script\.google\.com/macros/s/[A-Za-z0-9_-]{30,}/exec$ ]] || fail "this is not the address of a web app. It begins with https://script.google.com/macros/s/ and ends with /exec"
        printf '%s\n' "$address" > /etc/osswe-drive.conf
        echo "Sending the first trace. It can take a minute."
        systemctl start osswe-trace.service || { journalctl -u osswe-trace.service -n 10 --no-pager >&2; fail "nothing was received"; }
        echo "It is received. Look in the folder \"OST traces\" in your Google Drive."
        ;;
    drive-off)
        rm -f /etc/osswe-drive.conf
        echo "Nothing more is sent. What is in your Google Drive stays there."
        ;;
    only-cloudflare)
        case "${2:-}" in
            on)
                domain=$(sed -n 's/^OS_SWE_ALLOWED_ORIGINS=https:\/\///p' /etc/osswe.env)
                curl -sSI --max-time 20 "https://$domain/login" | grep -qi '^server: cloudflare' || fail "visitors do not come through Cloudflare yet, so this would close the site. Nothing has changed"
                /opt/osswe/firewall.sh cloudflare
                touch /etc/osswe-only-cloudflare
                echo "Only Cloudflare can reach the web server now. SSH is as before."
                ;;
            off)
                rm -f /etc/osswe-only-cloudflare
                /opt/osswe/firewall.sh open
                echo "Everybody can reach the web server again."
                ;;
            *) fail "usage: osswe only-cloudflare on|off" ;;
        esac
        ;;
    start-over)
        # install.sh asks with this word when the owner has already said yes on his own computer.
        [[ $# -eq 1 || ( $# -eq 2 && $2 == confirmed ) ]] || fail "usage: osswe start-over"
        accounts=0
        if [[ -f $data/accounts.db ]]; then accounts=$(sql "SELECT count(*) FROM account"); fi
        if [[ $# -eq 1 ]]; then
            echo "This removes ALL $accounts accounts with their decks, ratings and clans, all games and their records, the statistics and the older copies."
            echo "Only the problem reports stay. One copy of the rest is kept for 14 days."
            read -rp "Write DELETE ALL to do it: " answer
            [[ $answer == "DELETE ALL" ]] || fail "nothing has changed"
        fi
        systemctl stop osswe.service
        copy=/var/backups/osswe/before-start-over-$(date -u +%Y%m%dT%H%M%SZ)
        as_osswe mkdir "$copy"
        as_osswe find "$data" -mindepth 1 -maxdepth 1 ! -name reports -exec mv -t "$copy" -- {} +
        # The older copies are only deleted once this one is known to be whole.
        if [[ -f $copy/accounts.db ]]; then
            [[ $(as_osswe sqlite3 -batch -init /dev/null "$copy/accounts.db" 'PRAGMA integrity_check') == ok ]] || fail "the copy in $copy is not whole. The older copies are still there, and the game server is stopped"
        fi
        as_osswe find /var/backups/osswe -maxdepth 1 -name 'accounts-*.db' -delete
        systemctl start osswe.service
        echo "Removed $accounts accounts. The game server starts as new. The copy is $copy"
        ;;
    developer-code)
        [[ $# -eq 2 && $2 =~ ^[A-Za-z0-9_-]{2,20}$ ]] || fail "usage: osswe developer-code <name>"
        [[ $(sql "SELECT count(*) FROM account WHERE name_key = '${2,,}'") == 0 ]] || fail "$2 has an account already"
        code=$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')
        [[ ${#code} -eq 32 ]] || fail "could not make a code"
        hash=$(printf %s "$code" | sha256sum | cut -d ' ' -f 1)
        sql "INSERT OR REPLACE INTO password_reset (name_key, code_hash, valid_until) VALUES ('${2,,}', '$hash', CAST(strftime('%s', 'now') AS INTEGER) + $((hours * 3600)))"
        echo "To make the account $2, write the code from the email, a space, and this code: $code"
        echo "Do not show it to anybody. It works once in the next $hours hours."
        ;;
    training-games)
        [[ $# -eq 1 ]] || fail "usage: osswe training-games > <file>"
        [[ -d $data/training ]] || fail "no games are kept yet"
        [[ ! -t 1 ]] || fail "send this to a file: osswe training-games > games.tar"
        folders=(training)
        # With what the owners of robots have written about them.
        if [[ -d $data/robot-school ]]; then folders+=(robot-school); fi
        as_osswe tar -C "$data" -cf - "${folders[@]}"
        ;;
    *) fail "usage: osswe new-password <player name> | status | reports | report <name> | matches | match <game> | match-lines <game> | mail | drive | drive-off | only-cloudflare on|off | start-over | developer-code <name> | training-games" ;;
esac
