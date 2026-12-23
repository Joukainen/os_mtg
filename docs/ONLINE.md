# Running the server on the internet

Players connect to a proxy that handles HTTPS. The game server runs on the same computer and only listens to that proxy.

```
browser  --- HTTPS and WSS (TLS) --->  proxy  --- 127.0.0.1:8080 --->  game server
```

## What protects what

| Secret | Protected by |
|---|---|
| Your hand and library, from the opponent | The server never sends them. Encryption cannot help here, since the opponent's browser must be able to read what it receives |
| Everything that is sent, from others on the network | TLS. Use a standard proxy; do not build encryption into the game's own messages |
| Games in progress, in a copy of the database | AES-256-GCM. The key is in another file |
| Passwords | Salted BCrypt hashes. They are never stored |

Whoever controls the server can see everything, since the server must be able to deal the cards.

## Setting up a new server with Ubuntu 24.04 or 26.04

1. Create A records for the domain and for `www` that point to the IP address of the server.
2. Build the jar with `mvn package`. Copy it and the folder `deploy` to the server.
3. Run this on the server as root:

   ```
   bash deploy/install.sh arena.example.org server.jar
   ```

`install.sh` installs Java 21 and Caddy, opens only the ports for SSH, HTTP and HTTPS, turns on automatic security updates, and starts the
game server as the user `osswe`, which can only write to its own data folder. Caddy gets the certificate when the domain points to the server.

Run the same command with a new jar to update. It first copies the accounts, and keeps the old version as `/opt/osswe/osswe.jar.previous`.

| What | Where |
|---|---|
| Accounts, decks, games and the key | `/var/lib/osswe` |
| Copies from every night, kept for 14 days | `/var/backups/osswe` |
| Log | `journalctl -u osswe` and `journalctl -u caddy` |

The copies are on the same disk as the original, so also fetch them to another computer now and then. They do not contain `games.key`.

The script does not change how you log in to the server with SSH. Use a key, and turn off login with a password when the key works.

`.github/workflows/server-setup.yml` runs the script on a clean Ubuntu 24.04 and 26.04 when something in `deploy` is changed.

## Setting it up by hand

1. Point a domain name to the server, and open ports 80 and 443 only.
2. Start the game server with the profile `online`:

   ```
   OS_SWE_DATA_DIR=/srv/osswe OS_SWE_ALLOWED_ORIGINS=https://arena.example.org \
     java -jar os-swe-mtg.jar --spring.profiles.active=online
   ```

3. Start the proxy. `deploy/Caddyfile` is an example for [Caddy](https://caddyserver.com/docs/automatic-https), which gets and renews
   the certificate by itself. Any proxy can be used that passes WebSockets on, and that sets `X-Forwarded-For` and
   `X-Forwarded-Proto` itself instead of trusting what a browser sends in them.

With this profile, the server refuses to start without `OS_SWE_ALLOWED_ORIGINS`, listens to `127.0.0.1` only, and marks the login cookie as secure.

## Files

`OS_SWE_DATA_DIR` has two files. Git ignores both.

- `accounts.db`: accounts, profiles, saved decks, and games in progress.
- `games.key`: created at the first start. Without it, games in progress are lost, but not accounts. Keep it apart from backups of
  `accounts.db`. The key can instead be given in `OS_SWE_GAME_KEY` as 32 bytes in Base64, for example from `openssl rand -base64 32`.

## Restarts and time

- A game is saved after every decision, before the players see the result. After a restart, the players log in again and go on.
- An invitation or challenge that has not led to a game is lost. So is the result of a game that was already finished.
- Prefer to update the server when nobody is playing. A new version keeps a saved game that it cannot read and writes an error in the log,
  but the players cannot go on with it.
- The limits for `CLAIM_WIN` are house rules, in `os-swe.clock` in `application.yml`: 3 minutes without a connection, 30 seconds
  free for each decision but at most 3 minutes in one turn, and saved time that starts at 5 minutes and grows by 30 seconds for each quick turn, up to 10 minutes. They are not from any tournament rules.

## Not solved yet

- Anyone who can reach the server can create an account, and a lost password cannot be recovered.
- Players can delete their own account on the login page. It stays in the copies from before that day until those are deleted, so putting back
  a copy also brings back accounts that were deleted.
- A clan name is only what the player has written. Nobody checks who belongs to a clan.
- There is no limit on how many messages a logged-in player may send.
- Putting back a copy of the accounts has not been tried.
