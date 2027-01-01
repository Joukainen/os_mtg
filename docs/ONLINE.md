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

The copies are on the same disk as the original, so also fetch them to another computer now and then. They do not contain `games.key`, but the one that `osswe start-over` makes does.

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
| `sudo osswe mail` | Asks for an inbox and a key at AgentMail, so that the server can send codes. Until this is done, players are not asked for an address |
| `sudo osswe developer-code <name>` | Makes the code that is needed, together with the one from the email, to take a name in `OS_SWE_DEVELOPERS` |
| `sudo osswe drive` | Asks for the address of a script in your Google Drive, and sends traces there. `drive-off` stops it |
| `sudo osswe only-cloudflare on` | Lets the firewall take web visitors from Cloudflare only. `off` opens it for everybody again |
| `sudo osswe start-over` | Removes all accounts, games, records and statistics, but not the problem reports. It asks first, and keeps one copy for 14 days |
| `sudo osswe training-games > games.tar` | Packs the games that are kept for a training robot |

Players choose a new password themselves with a code by email, so `new-password` is for those who gave no address, or have lost it. Whoever has a code can take over the account. So be sure that you are talking to the player, and give
the code to nobody else. Only a hash of it is stored.

A report shows both hands and libraries, so do not read one from a game you are playing yourself. Reports are deleted after 90 days, and with
the account of the player who sent them. At most 500 are kept, 40 from each player, and a player can send 5 in an hour. They are not in the nightly copies.

A record of a game also shows both hands, so the same goes for those. Records are deleted after 90 days, or earlier if all of them together take more than 2 GB. They are kept when a player
deletes their account, since the opponent may need them; the page "Safety and your data" says so. The server can change its own files, but not the receipts that the players already have.

To make a training robot better, the server can keep the games of players you name: `bash install.sh <domain> <jar file> <player>`. Use it for
yourself, or for somebody who has said yes. Leave the name out the next time you run the script to stop it. A file has what the player saw before each
decision and what they decided, but not the hidden cards or the name of the opponent. At most 1000 games are kept, until the
account is deleted. They are not in the nightly copies.

In a draft, every player can choose "Let the robots learn from my draft". It is off until they do. When the draft is over or they leave it, their
picks, their deck and their result are kept in the same place, without names and without anything about the others.

## Behind Cloudflare

Cloudflare hides the address of the server only if nobody has seen it. So move the domain to Cloudflare first, with the DNS records proxied and SSL set to "Full (strict)", and
then set up a new server with `bash install.sh <domain> <jar file> <players> only-cloudflare`. Never write its address in a public place. If the domain has DNSSEC, turn it off and
wait until the old answers are forgotten before the name servers are changed. Cloudflare can read everything between the players and the server.

## Codes by email

Players can give an email address when they make an account, but nobody has to: the [Fan Content Policy](https://company.wizards.com/en/legal/fancontentpolicy) does not allow a fan site to require it. One address has one account. The codes are sent with [AgentMail](https://docs.agentmail.to).
Make an inbox there and a key that can only send and delete messages in that inbox, and run `sudo osswe mail`. The key is in `/etc/osswe-mail.env`, which
only root can read. The server stores a hash of the address, made with `games.key`, and deletes the message at AgentMail after 15 minutes, unless it is restarted
before that. Without `games.key`, the addresses are not recognized any more.

## Traces in your Google Drive

`deploy/google-drive` has a small script for your own Google account. It can add files to a folder of its own and nothing else, so somebody who breaks into the
server cannot change or delete what is already there. When you have run `sudo osswe drive`, the server looks every 15 minutes for logins, commands run as root, changed files,
new programs and errors, and sends what it finds, at least every six hours. The records of the games are sent as they are, encrypted. The key is not sent.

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

Premodern is being built step by step ([PREMODERN.md](PREMODERN.md)), and nobody sees it until it is opened. `OS_SWE_PREMODERN_PLAYERS`, names with commas between, opens it for these accounts only. Let them make their accounts first, since whoever has the name gets in. Give the names to `install.sh` like `OS_SWE_OWNER` below; they are kept at later updates, and an empty list (`OS_SWE_PREMODERN_PLAYERS=`) closes it again. `install.sh` only takes names with the letters A to Z, digits, `-` and `_`. Never write the names in Git. `OS_SWE_PREMODERN=true` opens it for everybody, but only when there are no names.

Some sleeves belong to one player, the first who writes the code for them. The codes are in `OS_SWE_SLEEVE_CODES`, as `sleeve=code` with commas between. Set it
like `OS_SWE_OWNER` below. It is kept at later updates, and without a code nobody can get the sleeve. The picture is
`src/main/resources/private/playmat/sleeve-<name>.webp`, which Git ignores.

The players in `OS_SWE_DEVELOPERS`, names with commas between, have the mark of the game behind their names. Without it, that is Joukainen.

The player in `OS_SWE_OWNER` can read what others write under "Report a problem", on a page of the client, but not the games that came with it. Make that
account first, since whoever has the name can read them. Without it, nobody can. Give it to `install.sh` once, and it is kept at later updates:
`sudo env OS_SWE_OWNER=<name> bash install.sh ...`. The client tells the players that Claude reads the reports too; change that text if it is not so on your server.

A table can be for a few players only. `src/main/resources/private/playmat`, which Git ignores, has the picture (`playmat.jpg`) and their names, one on each line (`players.txt`). The server gives it to nobody else, and a server that is built without these files has no such table.

`OS_SWE_TV=true` turns on a channel for a television at `/tv`: robots play each other with the shared decks, one game after the other, with both hands open. Nobody has to log in, and it can never show a game between people. The game waits when nobody watches. Now and then it shows which deck beats which. `OS_SWE_TV_MORE_GAMES=true` also plays games without a picture all the time, so that this table has more to tell; it uses about half of one processor core. Spellslingerx13 plays one of the decks with advice from its owner (`GrixisTempoAdvice`), and is counted apart from the same deck without it. The results are in `robot-results.json` in the data folder.
They see only what a player in the same seat sees, and are not counted as players.

`OS_SWE_PROXY13_DECK` is the file with the deck of "Robot Spellslingerx13", which anyone can play against and only its owner can teach. `install.sh` sets it when there is a folder
`proxy13` beside it with `deck.txt`, and also `Robot-Proxy13.json` and `Robot-Proxy13-notes.jsonl` if it has been taught on another computer. What it has learned on the server is never written over.

`OS_SWE_DATA_DIR` has two files and four folders. Git ignores them.

- `accounts.db`: accounts, profiles, saved decks and cubes, and games in progress.
- `games.key`: created at the first start. Without it, games in progress are lost, but not accounts. Keep it apart from backups of
  `accounts.db`. The key can instead be given in `OS_SWE_GAME_KEY` as 32 bytes in Base64, for example from `openssl rand -base64 32`.
- `reports/`: what players have reported, one readable file each. They are not encrypted, since whoever can read them can also read the key.
- `match-logs/`: the record of each game, one encrypted file each. They need `games.key` too.
- `robot-school/`: what the owner of a robot has taught it and written about it. It is copied every day together with the accounts.
- `training/`: the games of the players in `OS_SWE_TRAINING_PLAYERS`, one compressed file each, and the drafts of players who let the robots learn from them.

## Limits

- A network address can try to log in 100 times in 15 minutes, and 10 times with the same name. For IPv6, a whole network (/64) counts as one address. All addresses together can try 300 times in an hour with the same name, but
  that never keeps a player out who has logged in from the same place before.
- A network address can ask for 20 accounts in an hour. It can ask for 5 codes for a new password in an hour, and try 10 codes in 15 minutes.
- An email address gets at most 3 messages in an hour, and all together 200.
- A request can have 64 kB, a deck 250 cards, and the record of a game 3 MB. If the records take too much space, the largest go first.
- A player can keep 40 reports. A client that stops reading is disconnected when 1 MB waits for it, and never delays its opponent.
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

- Two accounts that play each other can move their ratings, also when they belong to the same person. A place in a season takes matches against
  eight different players, which makes it harder and not impossible. Look at the matches before you give anybody a prize.
- A reader of a copy of the database can try all codes from an email while they are valid, which is for 30 minutes.
- Anybody can create an account with a name and a password, and one person can have many.
- Players can delete their own account on the login page. It stays in the copies from before that day until those are deleted, so putting back
  a copy also brings back accounts that were deleted.
- A clan name is only what the player has written. Nobody checks who belongs to a clan.
- Putting back a copy of the accounts has not been tried.
