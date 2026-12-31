#!/usr/bin/env bash
# Sets up the game server on Ubuntu 24.04 or 26.04, or updates it to a new version. See docs/ONLINE.md.
# Run as root from the folder with the other files in deploy/:  bash install.sh <domain> <jar file> [players] [start-over | only-cloudflare]
# The games of these players are kept for a training robot. Several names have commas between them.
# With OS_SWE_OWNER=<name> before it, that player can read what the others report. It is kept at later updates. Make the account first.
# With OS_SWE_SLEEVE_CODES=<sleeve=code,...> before it, the first player who writes a code gets that sleeve. It is kept at later updates too.
# With OS_SWE_PREMODERN_PLAYERS=<name,...> before it, only these accounts can play Premodern. It is kept at later updates; empty closes it again.
# A folder proxy13 beside this file can have the deck of Robot Spellslingerx13 (deck.txt), and what its owner has taught it on another computer.
# With the word only-cloudflare, the firewall never takes web visitors from anywhere else. Use it on a new server when the domain is at Cloudflare already.
# With the word start-over, all accounts and games are removed before the new version starts. See "osswe start-over".
set -euo pipefail

fail() { echo "install.sh: $*" >&2; exit 1; }

[[ $# -ge 2 && $# -le 4 && ${4:-start-over} =~ ^(start-over|only-cloudflare)$ ]] || fail "usage: bash install.sh <domain> <jar file> [players] [start-over | only-cloudflare]"
domain=$1
jar=$2
training=${3:-}
owner=${OS_SWE_OWNER:-$(sed -n 's/^OS_SWE_OWNER=//p' /etc/osswe.env 2>/dev/null || true)}
codes=${OS_SWE_SLEEVE_CODES:-$(sed -n 's/^OS_SWE_SLEEVE_CODES=//p' /etc/osswe.env 2>/dev/null || true)}
# An empty list is a list too, so that the owner can close it.
premodern=${OS_SWE_PREMODERN_PLAYERS-$(sed -n 's/^OS_SWE_PREMODERN_PLAYERS=//p' /etc/osswe.env 2>/dev/null || true)}
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

[[ $EUID -eq 0 ]] || fail "run this as root"
[[ $domain =~ ^[a-z0-9-]+(\.[a-z0-9-]+)+$ ]] || fail "'$domain' is not a domain name, such as arena.example.org"
[[ -z $training || $training =~ ^[A-Za-z0-9_,-]+$ ]] || fail "'$training' is not a list of player names"
[[ -z $owner || $owner =~ ^[A-Za-z0-9_-]+$ ]] || fail "'$owner' is not a player name"
[[ -z $premodern || $premodern =~ ^[A-Za-z0-9_,-]+$ ]] || fail "'$premodern' is not a list of player names"
[[ -z $codes || $codes =~ ^[a-z]+=[A-Za-z0-9]+(,[a-z]+=[A-Za-z0-9]+)*$ ]] || fail "the codes of the sleeves must be written as sleeve=code, with commas between"
[[ -s $jar ]] || fail "cannot find the jar file '$jar'"
for file in Caddyfile cloudflare-ips.txt backup.sh firewall.sh osswe.sh trace.sh osswe.service osswe-backup.service osswe-backup.timer osswe-trace.service osswe-trace.timer; do
    [[ -f $here/$file ]] || fail "cannot find $here/$file"
done
. /etc/os-release
[[ $ID == ubuntu && ($VERSION_ID == 24.04 || $VERSION_ID == 26.04) ]] || fail "this is only made for Ubuntu 24.04 and 26.04, not ${PRETTY_NAME:-this system}"

echo "== Installing programs"
export DEBIAN_FRONTEND=noninteractive NEEDRESTART_MODE=a
apt-get update -q
apt-get install -y -q openjdk-21-jre-headless sqlite3 ufw unattended-upgrades curl gnupg ca-certificates
# Caddy's own package source, from https://caddyserver.com/docs/install.
curl -1sSLf https://dl.cloudsmith.io/public/caddy/stable/gpg.key \
    | gpg --dearmor --yes -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
curl -1sSLf https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt -o /etc/apt/sources.list.d/caddy-stable.list
chmod o+r /usr/share/keyrings/caddy-stable-archive-keyring.gpg /etc/apt/sources.list.d/caddy-stable.list
apt-get update -q
apt-get install -y -q caddy

echo "== Turning on automatic security updates"
cat > /etc/apt/apt.conf.d/52osswe <<'END'
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
Unattended-Upgrade::Origins-Pattern { "origin=cloudsmith/caddy/stable"; };
END

echo "== Opening only SSH, HTTP and HTTPS"
mkdir -p /run/sshd
ssh_ports=$( { sshd -T 2>/dev/null || true; } | awk '$1 == "port" { print $2 }')
for port in ${ssh_ports:-22}; do
    ufw allow "$port/tcp"
done
install -d -m 0755 /opt/osswe
install -m 0755 "$here/firewall.sh" /opt/osswe/firewall.sh
install -m 0644 "$here/cloudflare-ips.txt" /opt/osswe/cloudflare-ips.txt
# "osswe only-cloudflare on" makes this file too.
if [[ ${4:-} == only-cloudflare ]]; then touch /etc/osswe-only-cloudflare; fi
if [[ -f /etc/osswe-only-cloudflare ]]; then /opt/osswe/firewall.sh cloudflare; else /opt/osswe/firewall.sh open; fi
ufw --force enable

echo "== Installing the game server"
id osswe >/dev/null 2>&1 || useradd --system --home-dir /var/lib/osswe --shell /usr/sbin/nologin osswe
# The computer may have another version of Java as its default.
ln -sfn "/usr/lib/jvm/java-21-openjdk-$(dpkg --print-architecture)" /opt/osswe/java
install -d -m 0700 -o osswe -g osswe /var/lib/osswe /var/backups/osswe
install -m 0755 "$here/backup.sh" /opt/osswe/backup.sh
install -m 0755 "$here/osswe.sh" /opt/osswe/osswe.sh
install -m 0755 "$here/trace.sh" /opt/osswe/trace.sh
ln -sfn /opt/osswe/osswe.sh /usr/local/bin/osswe
install -m 0644 "$here/osswe.service" "$here/osswe-backup.service" "$here/osswe-backup.timer" "$here/osswe-trace.service" "$here/osswe-trace.timer" /etc/systemd/system/
printf '%s\n' "OS_SWE_ALLOWED_ORIGINS=https://$domain" "OS_SWE_TRAINING_PLAYERS=$training" "OS_SWE_OWNER=$owner" "OS_SWE_SLEEVE_CODES=$codes" "OS_SWE_PREMODERN_PLAYERS=$premodern" > /etc/osswe.env

# The robot stays when a later update comes without its folder. What it has learned on this server is never written over.
if [[ -s $here/proxy13/deck.txt ]]; then
    install -m 0644 "$here/proxy13/deck.txt" /opt/osswe/proxy13-deck.txt
    for file in Robot-Proxy13.json Robot-Proxy13-notes.jsonl; do
        if [[ -s $here/proxy13/$file ]]; then
            runuser -u osswe -- bash -c 'umask 077; cd /var/lib/osswe; mkdir -p robot-school; if [[ ! -e robot-school/$1 ]]; then cat > "robot-school/$1"; fi' - "$file" < "$here/proxy13/$file"
        fi
    done
fi
if [[ -f /opt/osswe/proxy13-deck.txt ]]; then echo 'OS_SWE_PROXY13_DECK=/opt/osswe/proxy13-deck.txt' >> /etc/osswe.env; fi

# A copy from before the update, in case the new version changes the database.
if [[ -f /var/lib/osswe/accounts.db ]]; then
    runuser -u osswe -- /opt/osswe/backup.sh
fi
install -m 0644 "$jar" /opt/osswe/osswe.jar.new
if [[ -f /opt/osswe/osswe.jar ]]; then
    cp -p /opt/osswe/osswe.jar /opt/osswe/osswe.jar.previous
fi
mv /opt/osswe/osswe.jar.new /opt/osswe/osswe.jar

systemctl daemon-reload
systemctl enable -q osswe.service osswe-backup.timer osswe-trace.timer
if [[ ${4:-} == start-over ]]; then /opt/osswe/osswe.sh start-over confirmed; else systemctl restart osswe.service; fi
systemctl start osswe-backup.timer osswe-trace.timer

echo "== Waiting for the game server"
for ((second = 0; ; second++)); do
    if curl -sf -o /dev/null http://127.0.0.1:8080/actuator/health; then break; fi
    if ((second >= 90)); then
        journalctl -u osswe.service -n 40 --no-pager >&2
        fail "the game server did not start. The previous version, if any, is /opt/osswe/osswe.jar.previous"
    fi
    sleep 1
done

echo "== Setting up HTTPS for $domain"
install -d -m 0755 /etc/systemd/system/caddy.service.d
proxies=$(tr '\n' ' ' < "$here/cloudflare-ips.txt")
printf '[Service]\nEnvironment="OS_SWE_DOMAIN=%s" "OS_SWE_PROXIES=%s"\n' "$domain" "${proxies% }" > /etc/systemd/system/caddy.service.d/osswe.conf
install -m 0644 "$here/Caddyfile" /etc/caddy/Caddyfile
OS_SWE_DOMAIN=$domain OS_SWE_PROXIES=${proxies% } caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile
systemctl daemon-reload
systemctl enable -q caddy
systemctl restart caddy

echo "== Done. The address is https://$domain once its DNS points to this server."
