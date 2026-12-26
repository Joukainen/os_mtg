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
#   osswe start-over                   deletes all accounts, after making a copy. It asks first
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
        [[ $# -eq 1 ]] || fail "usage: osswe start-over"
        echo "This deletes ALL $(sql "SELECT count(*) FROM account") accounts with their decks, ratings and clans, and all games in progress, also yours."
        echo "A copy is made first, and it is deleted after 14 days like the other copies."
        read -rp "Write DELETE ALL to do it: " answer
        [[ $answer == "DELETE ALL" ]] || fail "nothing has changed"
        systemctl stop osswe.service
        as_osswe /opt/osswe/backup.sh
        sql "BEGIN; DELETE FROM deck; DELETE FROM profile; DELETE FROM avatar; DELETE FROM rating; DELETE FROM password_reset; DELETE FROM saved_game; DELETE FROM signup; DELETE FROM account_email; DELETE FROM account; COMMIT; VACUUM;"
        echo "All accounts are deleted. The game server is stopped. Start it with: sudo systemctl start osswe.service"
        developers=$(sed -n 's/^OS_SWE_DEVELOPERS=//p' /etc/osswe.env)
        IFS=, read -ra names <<< "${developers:-Joukainen}"
        for name in "${names[@]}"; do
            [[ $name =~ ^[A-Za-z0-9_-]{2,20}$ ]] || continue
            code=$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')
            hash=$(printf %s "$code" | sha256sum | cut -d ' ' -f 1)
            sql "INSERT INTO password_reset (name_key, code_hash, valid_until) VALUES ('${name,,}', '$hash', CAST(strftime('%s', 'now') AS INTEGER) + 604800)"
            echo "The name $name can only be taken with the code from the email, a space, and this code, within 7 days: $code"
        done
        ;;
    training-games)
        [[ $# -eq 1 ]] || fail "usage: osswe training-games > <file>"
        [[ -d $data/training ]] || fail "no games are kept yet"
        [[ ! -t 1 ]] || fail "send this to a file: osswe training-games > games.tar"
        as_osswe tar -C "$data" -cf - training
        ;;
    *) fail "usage: osswe new-password <player name> | status | reports | report <name> | matches | match <game> | match-lines <game> | mail | drive | drive-off | only-cloudflare on|off | start-over | training-games" ;;
esac
