#!/usr/bin/env bash
# Copies the accounts, decks and games in progress while the server runs, and keeps the copies for 14 days.
# The key for the games is not copied, so a copy alone does not reveal any hidden cards.
set -euo pipefail
umask 077
# install.sh runs this as another user from a folder that user cannot read, and find would then fail.
cd /

folder=/var/backups/osswe
copy=$folder/accounts-$(date -u +%Y%m%dT%H%M%SZ).db

rm -f "$folder"/*.part
sqlite3 /var/lib/osswe/accounts.db ".timeout 10000" ".backup '$copy.part'"
[[ $(sqlite3 "$copy.part" 'PRAGMA integrity_check') == ok ]]
mv "$copy.part" "$copy"
find "$folder" -maxdepth 1 -name 'accounts-*.db' -mtime +14 -delete
# Made by "osswe start-over".
find "$folder" -maxdepth 1 -name 'before-start-over-*' -mtime +14 -exec rm -rf {} +
echo "Saved $copy"
