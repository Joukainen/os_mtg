#!/usr/bin/env bash
# Sends traces that can reveal something irregular to the Google Drive of the owner, where nobody on this server can change or delete them:
# logins, commands run as root, changed files, errors, the fingerprint of the program, and the encrypted records of the games.
# It does nothing until the owner has run "osswe drive". See docs/ONLINE.md. osswe-trace.timer runs it every 15 minutes.
set -euo pipefail
umask 077
cd /

address_file=/etc/osswe-drive.conf
state=/var/lib/osswe-trace
records=/var/lib/osswe/match-logs
# What the script in Google takes. A record is never above 3 MB.
largest=11000000
[[ -s $address_file ]] || exit 0
address=$(<"$address_file")
new=$(mktemp -d "$state/new.XXXXXX")
trap 'rm -rf "$new"' EXIT

# The address gives the right to add files, so it is not written where other users of this computer can see it.
send() {
    local answer
    answer=$(base64 -w 0 "$2" | curl -sSL --max-time 120 -H 'Content-Type: text/plain' --data-binary @- --config <(printf 'url = "%s?name=%s"\n' "$address" "$1"))
    [[ $answer == "OK $(sha256sum < "$2" | cut -d ' ' -f 1)" ]] || { echo "trace.sh: $1 was not received" >&2; return 1; }
}

# What should only change when the owner updates the server, or when Ubuntu updates itself.
snapshot() {
    local file
    shopt -s nullglob globstar
    for file in /opt/osswe/* /etc/osswe* /etc/caddy/* /etc/systemd/system/** /etc/ssh/sshd_config /etc/ssh/sshd_config.d/* /etc/ssh/*.pub /etc/sudoers /etc/sudoers.d/* \
        /etc/passwd /etc/group /etc/shadow /etc/crontab /etc/cron.*/* /var/spool/cron/crontabs/* /etc/ufw/user.rules /etc/ufw/user6.rules /etc/ld.so.preload /etc/pam.d/* \
        /root/.ssh/* /root/.bashrc /root/.profile /home/*/.ssh/authorized_keys /home/*/.bashrc /home/*/.profile /usr/sbin/sshd /usr/bin/sudo /usr/bin/caddy /usr/bin/bash; do
        if [[ -f $file ]]; then sha256sum "$file"; fi
    done | sort -k 2
    getent group sudo admin | sed 's/^/can become root: /' || true
    ss -ltnH | awk '{ print "listens on: " $4 }' | sort -u
    printf 'program: %s\n' "$(curl -sf --max-time 10 http://127.0.0.1:8080/api/program || echo 'the game server does not answer')"
}

# What is new in the journal since the last time that was sent. The first time, it is the last 30 days.
journal() {
    local cursor=$1 from=(--since '30 days ago')
    shift
    if [[ -f $state/$cursor ]]; then from=(--after-cursor "$(<"$state/$cursor")"); fi
    # The last line tells where to go on the next time.
    if ! journalctl -q --no-pager -o short-iso --utc --show-cursor "${from[@]}" "$@" > "$new/journal"; then
        echo ' ERROR The journal of the server could not be read'
        return
    fi
    sed -n 's/^-- cursor: //p' "$new/journal" | tail -n 1 > "$new/$cursor"
    if [[ ! -s $new/$cursor ]]; then rm "$new/$cursor"; fi
    grep -av '^-- cursor: ' "$new/journal" || true
}

# What strangers who try to log in leave behind, which would drown the rest. It only counts in lines from the login service itself: otherwise
# somebody could hide a command by having one of these words in it.
guessing='Failed password|[Ii]nvalid user|Connection (closed|reset)|Disconnect|disconnect|kex_|banner|authentication attempts|sshd:auth|authentication failure|Unable to negotiate|drop connection|Timeout before|Bad protocol|ssh_dispatch'
# By name too, since sudo is another program in newer versions of Ubuntu.
journal logins SYSLOG_FACILITY=4 + SYSLOG_FACILITY=10 + SYSLOG_IDENTIFIER=sudo + _COMM=sudo + _COMM=sudo-rs > "$new/all-logins"
guessing=$guessing awk '
    $3 ~ /^CRON(\[[0-9]+\])?:$/ { next }
    $3 ~ /^sshd(-[a-z]+)?(\[[0-9]+\])?:$/ && $4 != "Accepted" && $0 ~ ENVIRON["guessing"] { next }
    { print }' "$new/all-logins" | sed -E 's/(new-password) .*/\1 (name left out)/' > "$new/logins.txt" || true
guesses=$(grep -acE 'Failed password' "$new/all-logins" || true)
journal game -u osswe.service > "$new/all-game"
grep -aE ' (WARN|ERROR) |Started |Stopped |Main process exited' "$new/all-game" | tail -n 300 > "$new/game.txt" || true
snapshot > "$new/snapshot"
touch "$state/snapshot"
diff "$state/snapshot" "$new/snapshot" | grep -a '^[<>]' > "$new/changes.txt" || true
now=$(date '+%F %T')
if [[ -f $state/dpkg ]]; then since=$(<"$state/dpkg"); else since=0; fi
awk -v since="$since" '$1 " " $2 >= since && ($3 == "install" || $3 == "upgrade" || $3 == "remove" || $3 == "purge")' /var/log/dpkg.log > "$new/packages.txt" 2>/dev/null || true

# Sent when there is something to tell, and otherwise every six hours, so that silence is seen too.
quiet=$(find "$state/last" -mmin -360 2>/dev/null || true)
if [[ -s $new/logins.txt || -s $new/changes.txt || -s $new/game.txt || -s $new/packages.txt || -z $quiet ]]; then
    {
        echo "Trace of the server, $(date -u '+%F %T') UTC"
        echo "The hash of the trace before this one: $(cat "$state/last" 2>/dev/null || echo none)"
        printf '\n== Logins and commands as root\n'; cat "$new/logins.txt"
        echo "Wrong passwords for the server since the last trace: $guesses"
        printf '\n== Files and settings that have changed (< before, > now)\n'; cat "$new/changes.txt"
        printf '\n== Programs that Ubuntu has installed or removed\n'; cat "$new/packages.txt"
        printf '\n== Errors and restarts of the game server\n'; cat "$new/game.txt"
        printf '\n== The program that runs\n'; grep '^program: ' "$new/snapshot"
        printf '\n== The latest checks of the site by GitHub\n'
        curl -sf --max-time 20 'https://api.github.com/repos/Joukainen/os_mtg/actions/workflows/site-watch.yml/runs?per_page=5' \
            | grep -E '^ {6}"(created_at|conclusion|html_url)":' | sed 's/^ *//' || echo 'GitHub does not answer'
    } | tr -d '\000-\010\013-\037\177' > "$new/trace.txt"
    send "trace-$(date -u '+%Y%m%d-%H%M%S').txt" "$new/trace.txt"
    sha256sum < "$new/trace.txt" | cut -d ' ' -f 1 > "$state/last"
    mv "$new/snapshot" "$state/snapshot"
    for cursor in logins game; do if [[ -f $new/$cursor ]]; then mv "$new/$cursor" "$state/$cursor"; fi; done
    echo "$now" > "$state/dpkg"
fi

# The records are encrypted, and the key is never sent. A game that nobody has touched for a while is over, or waits for its players.
touch "$state/sent"
if [[ -d $records ]]; then
    failed=0
    while read -r file size; do
        # The game server owns this folder. What is in it is read as that user, so that a link in it cannot make this send something else.
        if ! timeout 30 setpriv --reuid=osswe --regid=osswe --clear-groups head -c "$((largest + 1))" -- "$records/$file" > "$new/record"; then
            echo "trace.sh: $file could not be read" >&2
        elif (( $(stat -c %s "$new/record") > largest )); then
            echo "trace.sh: $file is too large to send" >&2
            echo "$file $size" >> "$state/sent"
            continue
        elif send "match-$file" "$new/record"; then
            echo "$file $size" >> "$state/sent"
            continue
        fi
        # One that does not go through must not stop the others.
        failed=$((failed + 1))
        if (( failed >= 3 )); then break; fi
    done < <(find "$records" -maxdepth 1 -type f -regextype posix-extended -regex '.*/[0-9]{8}-[0-9]{6}-[0-9a-f-]{36}\.log' -mmin +15 -printf '%f %s\n' \
        | sort | { grep -vxFf "$state/sent" || true; } | head -n 40)
    # Forget those that are deleted here.
    while read -r file size; do if [[ -f $records/$file ]]; then echo "$file $size"; fi; done < "$state/sent" > "$new/sent"
    mv "$new/sent" "$state/sent"
    # Then the journal says that something is wrong, and it is tried again the next time.
    if (( failed > 0 )); then exit 1; fi
fi
