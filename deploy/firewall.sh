#!/usr/bin/env bash
# Who can reach the web server: "open" for everybody, or "cloudflare" for the addresses in cloudflare-ips.txt only. It never touches SSH.
set -euo pipefail
cd /
readarray -t addresses < /opt/osswe/cloudflare-ips.txt
[[ ${#addresses[@]} -ge 10 ]] || { echo "firewall.sh: the list of addresses is not whole" >&2; exit 1; }
case "${1:-}" in
    cloudflare)
        for address in "${addresses[@]}"; do ufw allow proto tcp from "$address" to any port 80,443 comment cloudflare > /dev/null; done
        for port in 80 443; do ufw delete allow "$port/tcp" > /dev/null; done
        ;;
    open)
        for port in 80 443; do ufw allow "$port/tcp" > /dev/null; done
        for address in "${addresses[@]}"; do ufw delete allow proto tcp from "$address" to any port 80,443 > /dev/null; done
        ;;
    *) echo "usage: firewall.sh open|cloudflare" >&2; exit 1 ;;
esac
