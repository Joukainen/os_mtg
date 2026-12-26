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

## What the owner can do

| Command on the server | What it does |
|---|---|
| `sudo osswe new-password "Player Name"` | Makes a code that works once in the next 48 hours. The player uses it with "I have a code for a new password" on the login page, and is logged out everywhere else |
| `sudo osswe status` | Tells how many are online and playing now, and how many players and games there have been each day for the last 30 days. Only numbers are stored, no names |
| `sudo osswe reports` | Lists the problems players have reported |
| `sudo osswe report <name>` | Shows a report with what the player wrote, everything that happened in the game, and the whole table |
| `sudo osswe matches` | Lists the records of the games from the last 90 days |
| `sudo osswe match <game>` | Checks one record and shows everything that happened, with the receipt that both players have. The first part of the game id is enough |
| `sudo osswe match-lines <game> > game.txt` | The exact text the fingerprints are made from, so that somebody else can check it |
| `sudo osswe training-games > games.tar` | Packs the games that are kept for a training robot |

Whoever has a code can take over the account, and there is no email address to check. So be sure that you are talking to the player, and give
the code to nobody else. Only a hash of it is stored.

A report shows both hands and libraries, so do not read one from a game you are playing yourself. Reports are deleted after 90 days, and with
the account of the player who sent them. At most 500 are kept, and a player can send 5 in an hour. They are not in the nightly copies.

A record of a game also shows both hands, so the same goes for those. Records are deleted after 90 days, or earlier if all of them together take more than 2 GB. They are kept when a player
deletes their account, since the opponent may need them; the page "Safety and your data" says so. The server can change its own files, but not the receipts that the players already have.

To make a training robot better, the server can keep the games of players you name: `bash install.sh <domain> <jar file> <player>`. Use it for
yourself, or for somebody who has said yes. Leave the name out the next time you run the script to stop it. A file has what the player saw before each
decision and what they decided, but not the hidden cards or the name of the opponent. At most 1000 games are kept, until the
account is deleted. They are not in the nightly copies.

In a draft, every player can choose "Let the robots learn from my draft". It is off until they do. When the draft is over or they leave it, their
picks, their deck and their result are kept in the same place, without names and without anything about the others.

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

Anyone can play against a robot when nobody else is online. There are three, each with one game at a time; `OS_SWE_ROBOTS` sets another number, and 0 turns them off.

The players in `OS_SWE_DEVELOPERS`, names with commas between, have the mark of the game behind their names. Without it, that is Joukainen.

A table can be for a few players only. `src/main/resources/private/playmat`, which Git ignores, has the picture (`playmat.jpg`) and their names, one on each line (`players.txt`). The server gives it to nobody else, and a server that is built without these files has no such table.

`OS_SWE_TV=true` turns on a channel for a television at `/tv`: robots play each other with the shared decks, one game after the other, with both hands open. Nobody has to log in, and it can never show a game between people. The game waits when nobody watches. Now and then it shows which deck beats which. `OS_SWE_TV_MORE_GAMES=true` also plays games without a picture all the time, so that this table has more to tell; it uses about half of one processor core. Proxy13 plays one of the decks with advice from its owner (`GrixisTempoAdvice`), and is counted apart from the same deck without it. The results are in `robot-results.json` in the data folder.
They see only what a player in the same seat sees, and are not counted as players.

`OS_SWE_DATA_DIR` has two files and three folders. Git ignores them.

- `accounts.db`: accounts, profiles, saved decks, and games in progress.
- `games.key`: created at the first start. Without it, games in progress are lost, but not accounts. Keep it apart from backups of
  `accounts.db`. The key can instead be given in `OS_SWE_GAME_KEY` as 32 bytes in Base64, for example from `openssl rand -base64 32`.
- `reports/`: what players have reported, one readable file each. They are not encrypted, since whoever can read them can also read the key.
- `match-logs/`: the record of each game, one encrypted file each. They need `games.key` too.
- `training/`: the games of the players in `OS_SWE_TRAINING_PLAYERS`, one compressed file each, and the drafts of players who let the robots learn from them.

## Limits

- An address can create 20 accounts in an hour, and all addresses together 200.
- A player can have 10 windows open, and send 80 messages at once and then 20 each second. More are refused, and after 400 refused ones the connection is closed.
- The limits are kept in memory, so they start again when the server is restarted.

## Restarts and time

- A game is saved after every decision, before the players see the result. After a restart, the players log in again and go on.
- An invitation or challenge that has not led to a game is lost. So is the result of a game that was already finished.
- Prefer to update the server when nobody is playing. A new version keeps a saved game that it cannot read and writes an error in the log,
  but the players cannot go on with it.
- The limits for `CLAIM_WIN` are house rules, in `os-swe.clock` in `application.yml`: 3 minutes without a connection, 30 seconds
  free for each decision but at most 3 minutes in one turn, and saved time that starts at 5 minutes and grows by 30 seconds for each quick turn, up to 10 minutes. They are not from any tournament rules.

## Not solved yet

- Anyone who can reach the server can create an account.
- Players can delete their own account on the login page. It stays in the copies from before that day until those are deleted, so putting back
  a copy also brings back accounts that were deleted.
- A clan name is only what the player has written. Nobody checks who belongs to a clan.
- Putting back a copy of the accounts has not been tried.
