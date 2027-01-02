# Client protocol

The client connects to `/ws/games` with a logged-in session and exchanges JSON text messages. The only binary messages are pictures from a camera, see
"Chaos Orb and Falling Star". The server decides
everything: it tells the client which choices exist, and the client answers with one of them. All ids are UUID strings.

## Versions

This is version 1. Say which version your client follows when it connects: `/ws/games?protocol=1`. Without it, the server takes it for version 1.

- `GET /api/protocol` answers `{"version": 1, "oldest": 1}` without a login: the version of the server, and the oldest one that still works.
- `GET /api/program` answers `{"fingerprint": "…", "files": 600, "privateFiles": 3}` without a login: which program the server was started from, counted as in `ProgramFingerprint.java`. The fingerprint is `null` when it was not started from a packed program.
- A connection with a version the server does not speak is closed at once, with code 4001 if the client is too old and 4002 if it is newer than the
  server. Tell the player, and do not connect again.
- The version goes up when a client that follows the one before would no longer work. New fields and new types of messages do not count, so a client
  must leave alone what it does not know.

## Client to server

```json
{"type": "DECIDE", "commandId": "<new UUID>", "gameId": "<UUID>", "expectedRevision": 1042, "payload": {"action": "PASS"}}
```

| `type` | Needs | Answer |
|---|---|---|
| `PING` | | `PONG` |
| `CREATE_GAME` | `payload: {"deck": {"Mountain": 20, ...}, "sideboard": {"Shatter": 3}, "bestOf": 3, "ruleset": "SWEDISH"}`; `sideboard` may be left out, `bestOf` is 1 (the default) or 3, and `ruleset` is `SWEDISH` if it is left out. See "Rulesets" | `GAME_CREATED` with the `gameId` to give to the opponent |
| `JOIN_GAME` | `gameId` and a deck payload without `bestOf`, which the other player has chosen. `ruleset` must be the one of the game, so that nobody plays by other rules than they expect | `GAME_UPDATE` to both players |
| `SYNC` | `gameId` of the game that is shown, if any | `LOBBY`, `DRAFT` if you are in one, and then `GAME_SNAPSHOT`, `GAME_CREATED` (still waiting for an opponent) or `NO_GAME`. A game that is over, with no match that goes on, is only sent when its `gameId` is given |
| `CHALLENGE`, `ACCEPT_CHALLENGE`, `DECLINE_CHALLENGE` | `payload: {"player": "Bo"}`; `CHALLENGE` can also have `bestOf` and `ruleset`. See "Players online" | `LOBBY` to everybody who sees a difference |
| `CHALLENGE_IN_LEAGUE` | `payload: {"player": "Bo"}`. See "The league" | the same |
| `WITHDRAW_CHALLENGE`, `LEAVE_MATCH` | | the same |
| `FIND_MATCH`, `STOP_SEARCH` | `FIND_MATCH` has a deck payload and `kind`, `CASUAL` or `RANKED`. Ranked is always `"bestOf": 3` and `SWEDISH`. See "Ratings" | the same, and `GAME_UPDATE` to both players when an opponent is found |
| `CHOOSE_DECK` | a deck payload without `bestOf` and `ruleset`. The deck must follow the rules that were agreed | the same, and `GAME_UPDATE` to both players when both have chosen |
| `SET_PROFILE` | `payload: {"affiliation": "WAK", "avatar": "dawnfist", "sleeve": "lmc", "hidden": false}` | the same |
| `UNLOCK_SLEEVE` | `payload: {"code": "..."}` | the same, with the sleeve chosen. Five wrong codes in ten minutes, and the player must wait |
| `DECIDE` | `gameId`, `expectedRevision` and a decision | `GAME_UPDATE` to both players |
| `SET_AUTOMATION` | `gameId` and settings, see "Automatic passing" | `GAME_SNAPSHOT` to you |
| `CONCEDE` | `gameId` | `GAME_UPDATE` to both players |
| `SIDEBOARD` | `gameId` and new cards, see "Best of three" | `MATCH` to both players, and `GAME_UPDATE` with the next game when both are ready |
| `OPEN_DRAFT`, `INVITE_TO_DRAFT`, `DECLINE_DRAFT`, `JOIN_DRAFT`, `LEAVE_DRAFT`, `START_DRAFT`, `PICK`, `BUILD_DECK`, `READY_FOR_MATCH` | see "Draft" | `DRAFT` to everybody at the table who sees a difference, and `LOBBY` |
| `CLAIM_WIN` | `gameId`, see "Time and lost connections" | `GAME_UPDATE` to both players |
| `ADDS_NUMBERS`, `LOCK_NUMBER`, `SHOW_NUMBER` | see "Shuffles that can be checked" | none, or `GAME_UPDATE` to both players when the cards are dealt |
| `MY_ROBOT`, `TEACH_ROBOT`, `CHANGE_LESSON`, `ROBOT_DECK`, `NOTE_ROBOT`, `CHANGE_NOTE`, `TURN_CONCEPT`, `SET_HABIT` | see "Your own robot" | `MY_ROBOT` to you |
| `TRY_ROBOT` | `payload: {"deck": "<id>"}` with one from `GET /api/decks/shared`, or `{}`. Only for guests, see "Without an account" | `GAME_UPDATE` to you, and `LOBBY` |
| `SHUFFLE_PROOF` | `gameId` of the last game in a match that is over, see "Shuffles that can be checked" | `SHUFFLE_PROOF` to you |

Leave out fields that are not used, or send null. Unknown fields are rejected.

## Server to client

| `type` | `payload` |
|---|---|
| `GAME_UPDATE` | `{"view": ..., "events": [...]}` |
| `GAME_SNAPSHOT` | `{"view": ...}` |
| `CLOCK` | the same as `view.clock`; the opponent has lost the connection or come back. Nothing else has changed, and `revision` is null |
| `MATCH` | the same as `view.match`, when something in it has changed between two games. `revision` is null |
| `LOBBY` | who is online, challenges and your profile, see "Players online" |
| `DRAFT` | the draft you are in, see "Draft" |
| `ADD_NUMBER` | what you are asked for before the cards are shuffled, see "Shuffles that can be checked" |
| `MY_ROBOT` | what your robot has learned and decided, see "Your own robot" |
| `SHUFFLE_PROOF` | everything that is needed to do the shuffles again, see "Shuffles that can be checked" |
| `CONFIRM_PAYMENT` | what would be tapped, see "Automatic tapping"; nothing has changed yet |
| `ERROR` | none; see `code` and `message` |

- A `GAME_UPDATE` with your own `commandId` means that your command was accepted. One command can give several updates with the same `commandId`. For the opponent's commands `commandId` is null.
- An `ERROR` with your `commandId` means that nothing changed. Codes: `ILLEGAL_ACTION`, `STALE_REVISION`, `INVALID_PAYLOAD`, `INVALID_COMMAND`, `INVALID_JSON`, `UNKNOWN_COMMAND`, `UNAUTHENTICATED`, `INTERNAL_ERROR`.
- Send `SYNC` after connecting, after reconnecting, and after `STALE_REVISION`. Ignore a view with a lower `revision` than the one you have in the same `gameId`.

## Without an account

`POST /api/guest` with the CSRF token logs somebody in as a guest, and answers 204. Whoever is logged in already stays the same. It answers 503 `FULL` with a `message`
when too many guests play (`OS_SWE_GUESTS`, 10 if it is not set, 0 for none), and 429 after 20 guests from the same place in an hour.

- `GET /api/account` then answers `{"name": "Guest 1234", "guest": true}`. The name has a space, which no account can have.
- `TRY_ROBOT` starts one game by the Swedish rules against a robot that is only there for this game. It never counts for anything.
- In that game a guest can do what everybody can. All other commands get the error `NEEDS_ACCOUNT`, and most of the addresses under `/api/` answer 403.
- `LOBBY` tells a guest nothing about the players, and nobody else is told that the guest is there.
- The game is deleted when it is over, and there is no record of it.

## Players online

`LOBBY` has everything a player sees outside the games. It never says anything about the decks or games of others. The news usually
come at once. After somebody has done more than 20 things in 10 seconds, the others are told within a second instead.

```json
{"you": {"name": "anna", "affiliation": "WAK", "avatar": "dawnfist", "rank": null}, "hidden": false, "sleeve": "lmc", "sleeves": ["fire", "lmc"],
 "players": [{"name": "Bo", "affiliation": null, "avatar": null, "rank": "GOLD_VETERAN", "status": "FREE", "robot": false}],
 "incoming": [{"name": "Bo", "affiliation": null, "avatar": null, "bestOf": 3, "ruleset": "SWEDISH"}], "outgoing": null, "match": null,
 "drafts": [{"id": "...", "players": [{"name": "Bo", "affiliation": null, "avatar": null}], "seats": 8, "withPower": true, "strong": false, "bestOf": 3, "cube": null}], "draft": null, "draftInvitations": [{"draft": "...", "from": {"name": "Bo", "affiliation": null, "avatar": null}}], "invitedToDraft": [], "developers": ["anna"],
 "ratings": {"casual": {"rating": 1520, "wins": 1, "losses": 0, "draws": 0, "placement": 9, "rank": null}, "ranked": {"rating": 1500, "wins": 0, "losses": 0, "draws": 0, "placement": 10, "rank": null}},
 "search": null, "looking": {"casual": 0, "ranked": 1}, "stake": null, "result": {"gameId": "...", "kind": "CASUAL", "rating": 1520, "change": 20, "rank": null, "newRank": false}}
```

- It is sent when something in it is different, and after `SYNC`. `revision` is a number that only belongs to this message: ignore one
  that is lower than the last, but start again after connecting.
- `players` are the others who are online and not hidden, `FREE`, `PLAYING`, `WITH_ROBOT`, `DRAFTING` or `DRAFTING_WITH_ROBOTS`.
  Somebody who is `WITH_ROBOT` plays a robot outside a draft, and can be challenged like one who is `FREE`. If they accept, that game stops without a winner,
  and the server has no game with its id any more. Somebody who is `DRAFTING_WITH_ROBOTS` sits at a draft table without other people and is not in the middle of a
  match there. They can be challenged too, and if they accept, the draft waits until they have played. With `"robot": true` the server plays. Robots are last, those that
  belong to somebody before the numbered ones, take every challenge at once, and are used exactly like other players. Their names have a space, which no account can have.
- `drafts` are the open tables, and `draft` is the `id` of the table where you sit. See "Draft".
- `draftInvitations` are the tables in `drafts` where somebody has asked you to sit down, the oldest first. `invitedToDraft` are the names
  of those who are asked to your own table, and have not answered.
- `incoming` are those who challenge you, `outgoing` is the one you have challenged. A player has one open challenge; a new one replaces
  it. It ends after 2 minutes, when it is refused or withdrawn, and when one of the two leaves or starts to play. After a refusal or a
  withdrawal, the same player cannot be challenged again by the same player for 2 minutes.
- The decks are chosen after `ACCEPT_CHALLENGE`: `match` is then `{"opponent": {...}, "bestOf": 3, "ruleset": "SWEDISH", "opponentConnected": true, "ready": false,
  "opponentReady": false}` for both. Each sends `CHOOSE_DECK`, and may change it until the other is ready too. The game then starts. The
  opponent is never told which deck it is. Either player can cancel with `LEAVE_MATCH`, and it ends by itself after 10 minutes.
- Two players who challenge each other to the same number of games have agreed. With another number, the last challenge replaces the first.
- `developers` are the players who build the game, also when they are offline. Show a mark behind their names. The owner of the server names them.
- `counts` is `{"online": 3, "games": 1, "accounts": 42}` for those in `developers`, and null for everybody else. Players who are hidden are counted, and robots are not.
- `rank`, `ratings`, `search`, `looking`, `stake` and `result`: see "Ratings".
- `guest` is true for somebody who plays without an account. See "Without an account".
- `affiliation` is a clan or team of up to 16 characters, or null. Show it as `[WAK]anna`. The player writes it, and nobody checks it.
- `avatar` is the picture the player has chosen, or null. It is one of `dawnfist`, `undertow`, `gravehook`, `cinderheel`, `bramblehorn`, `brassjaw`,
  `thunderpalm` and `duskveil`, with the picture at `/avatars/dawnfist.webp`. `SET_PROFILE` keeps it as it is when it is left out. It is also in the
  players of a game and the seats of a draft.
  Always send `name` alone. In a game it is in `players` of the view.
- `sleeve` is the back you have chosen for your cards, one of those in `sleeves`, or null if you have not chosen. `SET_PROFILE` keeps it as it is when it is
  left out. In a game, `players` has the sleeves of both.
  A sleeve can belong to one player alone, the first who writes its code with `UNLOCK_SLEEVE`. The others do not find it in `sleeves`.
  Its picture is at `/api/locked-sleeves/<name>`, and that of the others at `/img/sleeves/<name>.webp`.
- `ownCards` of each of the `players` in a game are the cards that look different when that player owns them, such as `{"Preacher": "demon"}`. It is only a look.
  The painting is at `/api/own-cards/<edition>`, and `/api/own-cards` has your own, for cards outside a game. Most players have none.
- A hidden player is missing from the lists of the others and cannot be challenged, but can challenge others. The profile is kept.
- `CREATE_GAME` and `JOIN_GAME` still work for a private game. They are refused while a match is being prepared.

## Ratings

Each player has one rating for casual matches and one for ranked. Both are Elo ratings that start at 1500.

- A match counts once, when it is over, whatever the number of games. Giving up, losing on time and leaving count as losses. A match that
  nobody won is a draw.
- Matches by challenge, by game code and from `FIND_MATCH` with `CASUAL` count as casual. Only `FIND_MATCH` with `RANKED` counts as ranked.
  Matches against robots and in drafts never count.
- A rating moves up to 40 points in each of the first 10 matches, and then up to 24. `placement` is how many of the 10 are left.
- `rank` belongs to ranked, and is null until `placement` is 0: `BRONZE_APPRENTICE` below 1450, `SILVER_DUELIST` from 1450, `GOLD_VETERAN`
  from 1550, `SAPPHIRE_ARCHMAGE` from 1650 and `RUBY_LEGEND` from 1750. `THE_NINE_MOXEN` are the nine players with the highest rating
  among those who have reached 1750, so it can be lost when somebody else climbs.
- `ratings` are your own. The others only see your `rank`. During a match, `stake` lets both players work out about how far apart they are.
- `stake` is what the match you are playing is worth, `{"kind", "win", "draw", "loss"}`: how much your rating moves, negative when it goes
  down. It is null when the match does not count, and when you are not playing.
- `champions` are the first three of the last season, the best first, also when they are offline. An element is null when that player has
  deleted the account. Show a badge behind their names.
- `GET /api/season` tells how the season goes, and answers 204 when there is none: `{"number", "start", "end", "players", "playersNeeded",
  "matches", "placeMatches", "placeOpponents", "badges", "ended", "you": {"matches", "opponents"}, "top": [{"place", "name"}]}`. `players` is
  how many have played at least `matches` ranked matches in the season. At `end` the ten best are written down, if `players` has reached
  `playersNeeded`; if not, when it does. `ended` is null until then, and `top` can still change. A place takes `placeMatches` ranked matches
  against `placeOpponents` different players. The ratings are not set back, and nobody is told the rating of another.
- `GET /api/rating-rules` has the numbers above, the lowest rating of each rank, and examples of what a win and a loss are worth.
- `search` is what you are looking for, `{"kind", "bestOf", "ruleset"}`, and null when you are not. Two players who look for the same are
  put together at once if their ratings are at most 200 apart, and otherwise when one of them has waited for 30 seconds. The search ends
  when you disconnect, start to play or sit down at a draft table. `looking` is how many others are looking.
- `result` is what your last match did to your rating, until you play again. `gameId` is the last game of that match. `newRank` tells that
  the rank is higher than before. It can come before or after the `GAME_UPDATE` that ends the game.

### The league

There is a new league every month in Swedish time. First everybody meets everybody in a group, and then the best play a cup.

- `GET /api/league` answers 204 when there is none: `{"next": {"month": "2027-03", "start", "signedUp", "waiting": ["Anna"], "fewest", "deck"}, "note",
  "current", "champions": [{"month", "name"}]}`. `current` is the league that goes on or else the last one, and null before the first:
  `{"month", "start", "groupsEnd", "end", "stage", "group", "groups", "rounds", "winner", "yours"}`. `stage` is `GROUPS`, `CUP` or `OVER`.
  A name is null for somebody who has deleted the account.
- `yours` are the matches you still have to play: `{"opponent", "note", "before", "playing", "time", "suggestedByYou", "agreed", "answerBefore"}`.
- `POST /api/league` with `{"note": "Evenings", "deck": {"name", "main", "sideboard"}}` signs up for the next one, `PUT` with the `month` too changes what is sent, and
  `DELETE` withdraws before it starts. The cards are copied, so a saved deck can be changed later without changing this one. `next.deck` and
  `current.deck` are your own, and nobody else gets them. The deck cannot be changed when the league has begun, unless `current.deck` is null.
- `POST /api/league/time` with `{"opponent": "Bo", "time": "2027-02-05T19:00:00Z"}` suggests when to play, and says yes if it is the time the
  opponent has suggested. Whoever suggested one in time, before `answerBefore`, and never got an answer wins without a match.
- `CHALLENGE_IN_LEAGUE` asks an opponent in `yours` to play now. It is a challenge with the `format` `LEAGUE`: best of three by the Swedish
  rules, and it counts as a ranked match. It starts as soon as it is accepted, with the decks that the two signed up with.

### Original cards

`originalArt` in the lobby says whether the pictures of the printed cards may be shown now. The browser shows them until the player chooses our paintings. A client must stop showing them as soon as it is
false. `/data/original-cards.json` has the first printings of each card: the id at Scryfall, the number in the address, the artist and the set. Show
the whole card with the name of the artist, and get the picture from Scryfall.

## Saved decks

These are ordinary requests with the login, not messages on the WebSocket. A `POST` or `DELETE` needs the `X-XSRF-TOKEN` header, like the login.

| Request | Answer |
|---|---|
| `GET /api/decks` | all decks of the player, ordered by name |
| `GET /api/decks/shared` | the decks that every player can use, as `{"id": ..., "name": ..., "creator": "...", "main": {...}, "sideboard": {...}}`. `creator` can be null |
| `GET /api/decks/rulesets` | see "Rulesets" |
| `POST /api/decks` with `{"name": "Burn", "main": {"Mountain": 20, ...}, "sideboard": {"Shatter": 3}}` | the saved deck; it replaces the player's deck with the same name |
| `POST /api/decks/<id>/plans` with `[{"name": "Against blue", "in": {"Red Elemental Blast": 4}, "out": {"Lightning Bolt": 4}}]` | the saved deck, which has these `plans` instead of those it had. They are for the owner only and are never a part of a match: a client uses them to fill in `SIDEBOARD` |
| `DELETE /api/decks/<id>` | 204, or 404 if the player has no such deck |

- A deck is `{"id": ..., "name": ..., "main": {...}, "sideboard": {...}, "problem": null}`. `problem` says why it cannot be played yet, such as too few cards.
- The shared decks are in `src/main/resources/decks/shared-decks.json`. They cannot be changed or deleted by a request. A player who saves one
  gets an own copy. The server does not start if one of them cannot be played.
- An unknown card or a missing name is refused with 400 and `{"code": "INVALID_DECK", "message": ...}`.
- `CREATE_GAME`, `JOIN_GAME` and `CHOOSE_DECK` do not use the saved decks. They take the cards of the deck and the sideboard.

Cubes are saved in the same way:

| Request | Answer |
|---|---|
| `GET /api/cubes` | all cubes of the player, ordered by name, as `{"id": ..., "name": ..., "cards": ["Abu Ja'far", ...]}` |
| `POST /api/cubes` with `{"name": "Old friends", "cards": ["Serra Angel", ...]}` | the saved cube; it replaces the player's cube with the same name |
| `DELETE /api/cubes/<id>` | 204, or 404 if the player has no such cube |

- A cube has one of each card, and only Old School cards that can be drafted: no basic lands and no cards for ante. Anything else is refused with 400 and
  `{"code": "INVALID_CUBE", "message": ...}`. It can be saved before it has the 360 cards that a draft needs. A player can have 50 cubes.
- `/data/cube-cards.json` has a guess at how strong each card is and what it is good for. The page uses it to suggest a cube. No rule depends on it.

## Rulesets

The players agree on one of these before they play: `SWEDISH`, `ATLANTIC`, `ETERNAL_CENTRAL`, `PACIFIC` or `X_POINTS`. `GET /api/decks/rulesets` explains them, in the
order they should be shown: `[{"id": "X_POINTS", "title": "X-points", "restricted": ["Ancestral Recall", ...], "points": {"Ancestral Recall": 6, ...},
"maximumPoints": 10, "manaBurn": true, "source": "https://..."}, ...]`. `points` is empty and `maximumPoints` is 0 for rules without points.

- Points are counted for every copy in the deck and the sideboard together.
- Saved and shared decks have `rulesets`: those they can be played by. A deck that no ruleset allows is not saved.
- `GameView.ruleset` says what the game is played by. Drafted decks have their own rules, and are always `SWEDISH` here.
- With mana burn, a player loses 1 life for each mana that is unspent when a step or phase ends (`MANA_BURNED`). It is not damage.
- Fallen Empires is legal in all of the Old School rules but the Swedish. The page has its cards in a file of their own, `/data/fallen-empires-cards.json`, so that it can say so. Drafts do not use them.
- Every list was read at its `source`. A change there must also be made in `Ruleset.java`.

## Shuffles that can be checked

The server locks a secret before a match, both players add a number of their own before each game, and the secret is shown when the whole match is over.
Then anybody who has played can do every shuffle again and see that nothing was changed on the way. Neither the server nor a player can choose the result
alone: the server has locked its secret before it hears a number, and both numbers are locked before one of them is shown.

A client that wants to add numbers sends `ADDS_NUMBERS`, without a payload, each time it connects and before `SYNC`. For every game it then gets

```json
{"type": "ADD_NUMBER", "gameId": "<UUID>", "payload": {"step": "LOCK_NUMBER", "lock": "790b...", "you": 0, "players": ["Anna", "Bo"], "locks": [null, null]}}
```

1. `LOCK_NUMBER`: make 32 random bytes and keep them. Send `LOCK_NUMBER` with `{"lock": "<lock of the number>"}`. The first lock counts, and another one is ignored.
2. `SHOW_NUMBER`: `locks` now has both locks, or null for a player who did not send one. Keep them, and send `SHOW_NUMBER` with `{"number": "<the number>"}`.
   A number that does not fit its lock is refused.
3. The cards are shuffled and dealt, and both players get the first `GAME_UPDATE`.

There are 4 seconds for each step. The game does not wait for a player who is too late or has not sent `ADDS_NUMBERS`; it begins without that number. While
the numbers are added there is no game to see: `SYNC` answers `NO_GAME` and asks again for what is missing.

`view.shuffleLock` is the lock of the secret, the same in every game of the match. It is null in a game that began before this existed.

When the match is over, `SHUFFLE_PROOF` answers

```json
{"secret": "1111...", "players": ["Anna", "Bo"],
 "games": [{"gameId": "<UUID>", "locks": ["dd00...", null], "numbers": ["2222...", null],
            "piles": [{"player": 0, "cards": {"Lightning Bolt": 4, "Mountain": 56}}], "dice": [[3, 4, 6, 1], [2, 5, 1, 1]]}]}
```

`piles` has every shuffle of a library in the game, in the order they happened, with the cards that were shuffled. This shows both decks to both players. Until
the match is over the answer is `ILLEGAL_ACTION`, also between two games.

How to do a shuffle again. `H(text)` is SHA-256 of the text in UTF-8, written as 64 lower-case hexadecimal digits. `secret` and the numbers are 32 bytes written the same way.

- The lock of the secret is `H("ost-secret:" + secret)`.
- The lock of a number is `H("ost-number:" + gameId + ":" + playerName + ":" + number)`.
- The seed of a game is `H("ost-seed:" + gameId + ":" + secret + ":" + number of player 0 + ":" + number of player 1)`, with `-` for a number that is missing.
- Chance comes in blocks: block `i`, from 0, of shuffle `n` of player `p` is `H(seed + ":" + p + ":" + n + ":" + i)`. `n` counts from 0 for each player and
  game. Each block is eight whole numbers of 32 bits, read from the left with the highest digit first.
- A number below `bound` is the next of these numbers that is lower than the largest multiple of `bound` that is not above 2^32, modulo `bound`. Those that
  are too high are skipped, so that every result is equally likely.
- Sort the cards by name, by the value of each UTF-16 unit. For `i` from the last card down to 1, swap card `i` with card number "below `i + 1`". The first card is then the top of the library.

The dice that decide who chooses who begins come from the same seed. Block `i`, from 0, is `H(seed + ":dice:" + i)`, and each die is a number below 6, plus 1. A throw is
four dice: two for player 0, and then two for player 1. When both have the same sum, the next four are thrown. Only the first game of a match has dice, and a single game;
`dice` in the proof has every throw, and is empty for the others.

To test a client: with secret `11` 32 times, number `22` 32 times from player 0, "anna", no number from player 1, and game `00000000-0000-0000-0000-000000000001`, the lock
of the secret is `790b796c15363cde4ba69a45c4e8b3e7e965efef6f7255575b72172e37844a06` and the lock of the number is `dd00ed01f57a9a34e89b5ce53e3b26a99120e2ef43399f4c75464fbf7e0b87e0`.
2 Ball Lightning, 4 Lightning Bolt, 1 Mishra's Factory and 3 Mountain are in the first shuffle of player 0: Lightning Bolt, Mountain, Lightning Bolt, Lightning
Bolt, Mountain, Mishra's Factory, Ball Lightning, Mountain, Lightning Bolt, Ball Lightning.
In the same game the dice are 2, 2, 6, 1, and in game `00000000-0000-0000-0000-000000000010` they are 3, 6, 5, 4 and then 2, 1, 6, 1.

Nine numbers for people. They are the first 36 digits of `shuffleLock`, four at a time, modulo 99, plus 1, in three rows of three. After the match one line of
three is asked for: the first eight digits of `H("ost-line:" + number of player 0 + ":" + number of player 1)` of the last game, modulo 8, in the
list rows from the top, columns from the left, the diagonal from the top left, and the one from the top right. Nobody knows which one before the match is over.

A client should not trust what the server says about it afterwards. The page from this server also checks that a number from the opponent has a lock that was
shown before its own number, that what was shuffled for the player is a deck this window sent, and that every game it saw under the same lock is in `games`.
Only a client from somebody else than the server proves anything against a server that also changes the page.

What this does not cover: cards that are discarded at random, coins, and Chaos Orb and Falling Star use other random numbers from the server, and
they cannot be checked afterwards. It also does not show whether a player had help from somebody. The way of the shuffle is a choice for this server.

## The record of a game

The server writes down everything that happens in a game with a person in it. `view.receipt` is null until the game is over. Then both players have the same:
`{"entries": 412, "fingerprint": "ab12..."}`. It is also null when the record is not whole. Each game of a match has its own.

An entry is one JSON object on one line, with `entry` (from 1), `at` (UTC), `before` and `what`. `before` is SHA-256 of the whole text of the entry before it, in UTF-8 without the
line break, and 64 zeros in the first one. The fingerprint is the same of the last entry. So whoever is given the text of a record can check it with the receipt, and no entry can be changed,
left out or added. The entries have the hidden cards of both players, so the server never sends them.

- `BEGAN` has the players, the names of all cards by id, each hand, and each library from the top. `GOES_ON_AFTER_RESTART` and `RECORD_BEGINS` tell the same in the middle of a game.
- `DECIDED` is what a player chose, `REFUSED` is a choice the rules did not allow, and `CONCEDED`, `CLAIMED_WIN_ON_TIME`, `SETTINGS`, `CONNECTED` and `DISCONNECTED` are what they say.
  `LEFT_TO_PLAY_A_PERSON` is a game against a robot that stopped because the player accepted a challenge.
- `HAPPENED` and `SERVER_ACTED_FOR` have the events, the cards that moved and the new life totals.
- `ENDED` is the last one, with who lost, and everything that decides the shuffles.

## Best of three

Two games must be won to win the match. `view.match` is null in a single game, and otherwise:

```json
{"bestOf": 3, "game": 1, "yourWins": 0, "opponentsWins": 1, "winner": null,
 "sideboarding": {"main": {"Mountain": 20, ...}, "sideboard": {"Shatter": 3}, "ready": false, "opponentReady": false,
                  "youChoose": true, "youBegin": true, "secondsLeft": 180, "limited": false}}
```

- `game` counts from 1. A drawn game does not count as a win for anyone, so there can be more than three. `winner` is the name of the player who has won the match.
- `sideboarding` is there when a game is finished and the match is not. `main` and `sideboard` are your own cards. You are never told anything
  about the opponent's, except `opponentReady`.
- Answer with `SIDEBOARD` and `{"deck": {...}, "sideboard": {...}, "begin": true}`. It must be the same cards as before, together. The deck needs at
  least 60, and the sideboard can have at most 15. When `limited` is true, the cards come from a draft: the deck needs at least 40, the
  sideboard has no limit, and any number of basic lands can be added without being in `sideboard`. It can be sent again until the opponent is ready too.
- The loser of the last game chooses who begins the next one: `youChoose` is then true, and `begin` may be sent. It is `true` if it is left out. Only that player may send it.
  After a draw, the same player chooses again. A coin is flipped for the first game.
- The next game starts when both are ready, or after 3 minutes with the cards each player has sent, or had in the last game. It is a `GAME_UPDATE` with another
  `gameId` and a `game` that is one higher.
- `CONCEDE` gives up only the game. `LEAVE_MATCH` between two games gives up the match; during a game it does nothing. `CLAIM_WIN` wins the whole match.
- Both players are `PLAYING` until the match is over. The match goes on after a restart of the server.
- The numbers of cards are rules (CR 100.2a, 100.4a), and so is who chooses (CR 103.1). The 3 minutes, and that too much time loses the match, are choices for this server.

## Draft

Two to eight players pick cards from packs, build decks of at least 40 cards and play Swiss rounds against each other. Robots take the
empty seats, build decks and play the matches. Matches between two robots are played without pauses, and nobody can watch them. A player sits at one table at a time.

`seats` says how many play. Eight packs always go around the table, so ghosts draft on the places that are left when `seats` is less than
eight, spread between the others. They take cards like robots, play no matches, and are gone from `players` when the picks are over.

| `type` | `payload` | When |
|---|---|---|
| `OPEN_DRAFT` | `{"seats": 8, "withPower": true, "strong": false, "bestOf": 3}`; `strong` is false if it is left out. With `"cube": id` one of your own cubes is drafted, and `withPower` and `strong` are not used | not in a game, a match or another draft |
| `JOIN_DRAFT` | `{"draft": id}` from `LOBBY.drafts` | the same |
| `INVITE_TO_DRAFT` | `{"player": "Bo"}`. The player must be online, visible and free. Whoever says no cannot be asked again by you for ten minutes | you sit at a table that has not started, and there is a seat |
| `DECLINE_DRAFT` | `{"draft": id}` | always. An invitation also ends when the table is full, starts or closes, or when the one who sent it leaves |
| `START_DRAFT` | | only `host`, while the table is `OPEN` |
| `PICK` | `{"card": "Fireball"}` | a card in the pack in front of you |
| `TAKE_LINE` | `{"grid": 3, "line": 4}`; lines 0 to 2 are the rows from the top, and 3 to 5 the columns from the left | in a draft with `"open": true`, when `grid.turn` is you. `grid.theirRecent` is what the other took the last three times; older choices are not sent again |
| `BUILD_DECK` | `{"deck": {"Mountain": 9, ...}, "ready": true}` | only drafted cards and basic lands. With `ready: false` it is kept, however small it is |
| `READY_FOR_MATCH` | | before a round |
| `TRAIN_ROBOTS` | `{"allowed": true}` | at a table, until the draft is over. See `learning` |
| `LEAVE_DRAFT` | | always. During the picks a robot takes the seat |

`DRAFT` is sent to each player when something in it is different, and after `SYNC`. Its `revision` works like the one of `LOBBY`.

```json
{"id": "...", "phase": "DRAFTING", "host": "anna", "seats": 8, "withPower": true, "strong": false, "bestOf": 3,
 "players": [{"name": "anna", "affiliation": null, "avatar": null, "robot": false, "ghost": false, "connected": true, "packs": 1, "picked": 3, "ready": false}, ...],
 "picking": {"pack": 1, "packs": 3, "packSize": 15, "toRight": false, "cards": ["Fireball", ...], "picks": ["Shatter", ...],
             "millisLeft": 41000, "millisFull": 46000, "hurried": false},
 "building": null, "playing": null, "learning": false, "cube": null, "waits": false}
```

- `phase` is `OPEN`, `DRAFTING`, `BUILDING`, `PLAYING` or `OVER`. While the table is open, `players` stand in the order they sat down. After
  that you are the first, the next one sits to your left, and so on around the table.
- `cards` is the pack in front of you, and empty while you wait. `picks` are your own. You are never told what the others have picked, which
  packs wait for you or who holds which card; only how many packs and picks each has.
- `robot` is also true for a player who has left, and then a robot picks but nobody plays. A robot that plays is always `ready`. Its name has a space.
  `ghost` is true for one that only drafts, and `robot` is then true as well.
- `learning` says whether you let the robots learn from this draft, and is false until you send `TRAIN_ROBOTS`. If it is true when the draft is over
  or you leave it, the server keeps your picks with the cards you could choose from, your deck and your result. It has no names, and the others are not told.
- `cube` is `{"name": "Old friends", "size": 360, "cards": [...]}` when somebody has made what is drafted. `cards` is null after the draft has started. The cards
  are those that were in the cube when the table was opened. They are only shuffled and dealt, without places for rares and lands.
- `waits` is true while the time at the table stands still, because you play a person outside the draft, and for ten seconds afterwards.
- `building` is `{"drafted": [...], "deck": {...}, "ready": false, "minimum": 40, "secondsLeft": 600}`.
- `playing` is `{"round": 1, "rounds": 3, "secondsLeft": 60, "matches": [{"one": "anna", "two": "Bo", "started": false, "over": false,
  "winner": null, "score": null}], "standings": [{"place": 1, "player": "anna", "points": 3, "wins": 1, "draws": 0, "losses": 0,
  "opponentsMatches": 0.33, "games": 1.0, "opponentsGames": 0.33}],
  "deck": {"Mountain": 9, ...}}`. `deck` is your own, and nobody else is told what is in it. `two` is null for a
  player without an opponent, which counts as a win. `score` is `{"one": 2, "two": 1, "drawn": 0}` when a match is over: the games that each of the two won.
  The last three numbers of a standing are the tiebreakers, in that order, between 0.33 and 1: the match wins of the opponents, the own game wins and the game wins
  of the opponents. Players who are the same in all of it share the place. A match starts as a `GAME_UPDATE` when both are ready or the time is up.
- The robot that belongs to a player at the table takes one of the empty seats if it is free, and plays its owner in the first round. It picks like the
  other robots, and is told nothing about what its owner takes.
- With `strong`, a pack of 15 has four strong cards first, then three uncommons, seven commons and a land, which is a strong one as long as
  there are any. The strong cards are in `cards/strong-cards.json`.
- Otherwise, a pack of 15 has two rares first, then four uncommons, eight commons and a land that is not basic, all drawn at random from the cube,
  where there is one of each card. The rarities are those of the first set of each card, see `cards/rarities.json`. The order stays the same
  while the pack goes around.
- When the time for a pick is up, the server picks. After two such picks in a row, `hurried` is true and the player has only 5 seconds for each
  pick, so that the others do not wait for somebody who is away. All of the time comes back when the player takes a card. When the time for building is up, it completes the deck.
  It does so earlier for a player who has had no connection for 2 minutes, if everybody else is ready.
- The draft goes on after a restart of the server. A result is shown for 30 minutes.
- Choices for this server, which can be changed: 10 seconds and 3 more for each card in the pack, 10 minutes to build, 1 minute before a
  round, three rounds (one for two players), and 3 points for a win and 1 for a draw.

## Your own robot

A server can have a robot that belongs to one player. `ownRobot` in `LOBBY` is its name, and null for everybody else, whose commands here are refused.

| `type` | `payload` |
|---|---|
| `MY_ROBOT` | `{"looking": true}` during a game against it, and false when you have finished looking |
| `TEACH_ROBOT` | `{"moment": "<id>", "verdict": "DO", "deed": {...}, "when": [...]}`; `verdict` is `DO` or `DONT` |
| `CHANGE_LESSON` | `{"lesson": "<id>", "on": false}`, or without `on` to take it away |
| `ROBOT_DECK` | `{"deck": "Dimir Parfait"}`, one of `decks` or `savedDecks`, or null to take `decks` in turn |
| `NOTE_ROBOT` | `{"moment": "<id>", "text": "..."}`, at most 3000 letters, for whoever builds the robot. `moment` may be left out |
| `CHANGE_NOTE` | `{"note": "<id>", "text": "..."}`, or without `text` to take it away |
| `TURN_CONCEPT` | `{"concept": "<id>", "on": false}` |
| `SET_HABIT` | `{"deck": "Dimir Parfait", "habit": "ATTACKS", "way": "MORE"}`; `way` is one of those in `choices` |

- All of them are answered by `MY_ROBOT` with `robot`, `decks` (those it has concepts for), `savedDecks` (the others you have saved), `deck`, `concepts` (`{"id", "deck", "title", "text": [...], "on"}`, everything that is built in), `habits` (`{"id", "title", "choices": [{"way", "text"}]}`), `ways` (by the name of a deck, what is set for each habit; one that is missing is `USUAL`), `drafts` (how many of yours it has), `lessons` (the newest first), `results` and `notes` (`{"id", "at", "changed", "text", "built", "deck", "turn"}`, the newest first; the last two are what it played and the turn when the note is about a moment, and otherwise null).
- While you look, there is also `moments`, its latest decisions, the newest first. The robot waits while you look, but at
  most five minutes since the last `MY_ROBOT`, so send it again for as long as the window is open. It never claims a win on time while you are connected.
- A moment has `turn`, `step`, `ownTurn`, `hand` (the cards it held), `asked` (the kind of the decision), `did` and `could` (deeds), and `conditions`, what was true then.
- A deed has `act` (`PLAY_LAND`, `CAST`, `USE`, `ATTACK`, `BLOCK`, `TAKE`, `KEEP` or `MULLIGAN`), `card`, `ability` and its `text`, `target` (the name of a
  card, or `PLAYER`), `theirs` (whether the target belongs to the opponent of the robot), and for `TAKE` `asked`, since the best card to find is not the
  best one to discard. Send it back as it was. For `DONT`, `target` and `theirs` can be null: whatever it is aimed at.
- A condition has `what` and either `text` (the name of a card or a step) or `compare` (`AT_LEAST` or `AT_MOST`) with `number`. All of them must hold, and
  a lesson without any always counts. The newest lesson counts the most, and `DONT` is stronger than `DO`.

## The view

The exact fields are in `GameView.java`. The most important ones:

- `you`, `players` (you first), `hand`, `stack` (the last object resolves first), `attacks`, `activePlayer`, `step`, `turn`.
- `phase`: `OPENING_HANDS`, `PLAYING` or `FINISHED`. `winner` is null for a draw.
- `waitingFor`: the player who must act. `decision` is null when that is not you. Both are null while the server passes for a player; the next update follows at once.
- `blackjack`: the latest flip of Chaos Orb or Falling Star of this turn, or null. Cards can be hidden from the other player while they are drawn. See "Chaos Orb and Falling Star".
- `automation`: your settings for automatic passing. The opponent never sees them.
- Cards have a stable `id` for the whole game. Use it as the key of the card element. A card that is exiled face down has another `id`, which
  only stands for its place in the pile, and `cardId` is null when it goes there.
- Cards in the opponent's hand and in libraries are never sent, only their number. The exceptions are `decision.cards`, when a card lets you search or look at them, and `revealed` and `topCard` of a player, which a card says that both players may see.
- `summoningSick` is also true for a land that came this turn and can become a creature, such as Mishra's Factory. It can be tapped for mana, but it could not attack.
- `counters` of a card has the counters on it by kind. A color or land type that was chosen for a permanent is the last line of its `rulesText`.
- `clock`: how much time is left, see "Time and lost connections". Null when the game is finished.
- `dice`: while the opening hands are settled in a game that began with dice, otherwise null. `rolls` has every throw in order, with the two dice of each player by id;
  only the last throw has a winner. `winner` chooses who begins, and `beginner` is null until that is chosen. Nobody has any cards before that.
- `receipt`: the fingerprint of the record of the game, when it is over. See "The record of a game".
- `match`: the match this game belongs to, see "Best of three". Null for a single game.
- `subgame`: how many games wait for this one because of Shahrazad; normally 0. See "Shahrazad".
- A face-down creature (Illusionary Mask) looks like a 2/2 without a name. Only its controller gets its real name, in `rulesText`.

## Decisions

`decision.kind` says what to ask the player, and which `action` answers it:

| `kind` | Use | Answer |
|---|---|---|
| `PLAY_OR_DRAW` | before the cards are dealt, for the player whose dice have the higher sum | `{"action": "PLAY_FIRST"}` or `{"action": "DRAW_FIRST"}` |
| `KEEP_OR_MULLIGAN` | asked again for each new hand of seven cards; `mulligans` of the player says how many cards must be put back after `KEEP` | `{"action": "KEEP"}` or `{"action": "MULLIGAN"}` |
| `PUT_ON_BOTTOM` | after `KEEP`, one card for each mulligan: choose `minimum` of `options` | `{"action": "PUT_ON_BOTTOM", "cards": [...]}`; the last card ends up lowest |
| `PRIORITY` | `actions` | `{"action": "PASS"}` or one of the actions below |
| `DECLARE_ATTACKERS`, `DISCARD_TO_HAND_SIZE`, `LEGEND_RULE`, `UNTAP_ONE_LAND` | choose `minimum` to `maximum` of `options` | `{"action": "CHOOSE", "cards": [...]}` |
| `SEARCH_LIBRARY` | choose one of `options`; `cards` shows them, sorted by name | `{"action": "CHOOSE", "cards": [...]}` |
| `CHOOSE_TARGET`, `CHOOSE_COST`, `CHOOSE_PERMANENTS`, `CHOOSE_CARDS`, `CHOOSE_SOURCE` | choose `minimum` to `maximum` of `options`: the target of a triggered ability, what to pay with, what a spell or ability asks for, or a source of damage | `{"action": "CHOOSE", "cards": [...]}` |
| `MAY` | "You may": the one option means yes, none means no | `{"action": "CHOOSE", "cards": [...]}` |
| `CHOOSE_OPTION` | choose one of `options`; `labels` says what each means, such as a color, a number or a card name. There can be hundreds of card names | `{"action": "CHOOSE", "cards": [...]}` |
| `ORDER_CARDS` | all of `options`, with the card that ends up on top first | `{"action": "CHOOSE", "cards": [...]}` |
| `ORDER_TRIGGERS` | your abilities that triggered at the same time: all of `options`, with the one that is to happen first in front. `labels` has the card and what the ability says. Only asked if they are different. With `"always": true` the server uses the same order without asking when the same abilities trigger together again in this game; it forgets that if it is restarted | `{"action": "CHOOSE", "cards": [...], "always": false}` |
| `LOOK_AT_CARDS` | show `options`; there is nothing to choose | `{"action": "CHOOSE"}` |
| `NEW_TARGETS` | new targets for a copy of a spell, in the order of the old ones, or none to keep them | `{"action": "CHOOSE", "cards": [...]}` |
| `KEEP_TAPPED`, `UNTAP_ONLY_ONE` | in the untap step: what stays tapped, or the only one that untaps | `{"action": "CHOOSE", "cards": [...]}` |
| `PAY_COST` | choose one of `options` to pay for the ability on top of the stack, or none to refuse. An option is a permanent to tap, or the source of the ability, which means the mana pool. The question comes again until the cost is covered | `{"action": "CHOOSE", "cards": [...]}` |
| `CHOOSE_UPKEEP_TARGET` | choose the creature The Abyss destroys | `{"action": "CHOOSE", "cards": [...]}` |
| `COPY_ARTIFACT` | choose the permanent to copy, or none | `{"action": "CHOOSE", "cards": [...]}` |
| `SACRIFICE_LANDS`, `DISCARD_CARDS`, `SACRIFICE_CREATURES` | choose what to lose to Balance; `DISCARD_CARDS` is also used by Recall | `{"action": "CHOOSE", "cards": [...]}` |
| `RETURN_TO_HAND` | choose cards in your graveyard | `{"action": "CHOOSE", "cards": [...]}` |
| `ORB_AIM`, `ORB_GENTLEMAN`, `ORB_DRAW`, `ORB_REAL`, `ORB_HIT` | see "Chaos Orb and Falling Star" | `{"action": "CHOOSE", "cards": [...]}` |
| `DECLARE_BLOCKERS` | `blocks`: attackers by possible blocker | `{"action": "BLOCK", "blocks": {"<blocker>": "<attacker>"}}` |
| `ASSIGN_COMBAT_DAMAGE` | `divisions` | `{"action": "ASSIGN_DAMAGE", "damage": {"<attacker>": {"<recipient>": 2}}}` |

- For `PRIORITY` in your own turn before the attack, `attackers` has the creatures that can attack if you `PASS` now. The next question is then `DECLARE_ATTACKERS`, unless the opponent does something first or you have a stop at the beginning of combat. After `PASS_TURN` you do not attack.
- For `PRIORITY`, `triggersNext` has the opponent's cards that will trigger at the beginning of the next step, if that is a draw step or an end step and nothing changes before it. Show their names as a small hint.
- `prompt` is the rules text of the card that asks, or null. Show it: the kind alone does not say what the choice is for.
- An option is a card, a player, an object on the stack, or something with a text in `labels`. `cards` shows the options that are not visible anywhere else.
- `required` has the creatures that must attack or must block if they can. A declaration without them is refused.
- `blocksEach` says how many attackers a creature may block, if it is more than one. Send all of them in `moreBlocks`: `{"action": "BLOCK", "moreBlocks": {"<blocker>": ["<attacker>", "<attacker>"]}}`.
- Attackers can be sent in bands: `{"action": "CHOOSE", "cards": [...], "bands": [["<attacker>", "<attacker>"]]}`. In `attacks`, `band` has the other attackers in the same band.
- The player who answers is not always the one whose card asks. Word of Command makes one player choose for the other, and sends them the cards they need to see.

For `PRIORITY`, each entry in `actions` can be sent back as it is described:

| `kind` | Answer |
|---|---|
| `PLAY_LAND` | `{"action": "PLAY_LAND", "cardId": ...}` |
| `ADD_MANA` | `{"action": "ADD_MANA", "cardId": ..., "mana": ...}` |
| `CAST` | `{"action": "CAST", "cardId": ..., "targetId": ..., "x": ..., "moreTargets": [...]}` |
| `USE_ABILITY` | `{"action": "USE_ABILITY", "cardId": ..., "ability": ..., "targetId": ..., "x": ..., "moreTargets": [...]}` |

- `manaLoops` has your permanents that make more mana than it costs to untap them, such as Basalt Monolith with Power Artifact, once you have untapped them that way three times this turn. `{"action": "REPEAT_FOR_MANA", "cardId": ..., "x": 1000}` makes at least `x` mana, from 1 to 1000. The first round is played, and the opponent gets priority with the ability on the stack.
- The opponent then has `repeating`: `cardId`, the `rounds` that are left, the `gain` of each and the `total` mana afterwards. `PASS` allows all of it. `{"action": "PASS", "x": 5}` allows the rounds before the fifth, and asks again in that one. If the opponent does anything else, nothing more is repeated. If they can do nothing, the server passes for them as usual.
- `{"action": "ADD_ALL_MANA"}` taps everything in `allMana` for mana. That is all you can tap without anything else happening: nothing that is sacrificed, deals damage or triggers. A permanent with several colors makes the one your hand asks most for.
- The `limitedMana` of a player is the part of `mana` that can only be spent on some spells: `[{"mana": "CCC", "use": "artifact"}]` after Mishra's Workshop is tapped.
- `{"action": "UNDO_MANA"}` untaps everything in `undoMana` and takes its mana back. With a `cardId` it untaps only that permanent. Until you do anything else than making mana, that is everything you have tapped, also Black Lotus and City of Brass. After that, it is what still has all of its mana unused, in the same step, unless tapping it did more than make mana. Nothing can be taken back when the opponent has done anything else than pass, or after the server has restarted.

- Send a `targetId` from `targets` if that list is not empty. A target can be a player, a permanent, an object on the stack or a card in a graveyard. Send `x` from 0 to `maximumX` if it is not null.
- `CAST` and `USE_ABILITY` are offered when the mana pool and what can be tapped are enough. `taps` has the permanents that would be tapped for the lowest cost, and is empty if the pool is enough. Another X or more targets can need more.
- `changedCost`, for example `"{1}"`, is what a `CAST` or `USE_ABILITY` costs now when other cards have changed the printed cost, such as Power Artifact or Gloom. Otherwise, and for a cost with X, it is null.
- For `CAST`, `mana`, for example `"RRC"`, says exactly what to spend from the pool. Nothing is then tapped automatically.
- A permanent can have several abilities, one action for each. Send back `ability` as it is; `text` is the rules text to show.
- Choose from `minimumTargets` to `maximumTargets` of the targets. Send the first as `targetId` and the others as `moreTargets`. For Fireball, each target after the first makes the highest `x` one lower.
- When `divided` is not 0, the player divides that much damage as they choose (Pyrotechnics). Name a target once for each damage it gets, `divided` names in all. With fewer names, the server spreads the damage evenly.
- `CAST` also has `ability` and `text` for a "choose one" spell, with one action for each choice.
- In a division, `power` must be dealt in full. `attackerId` is the creature that deals the damage, which can also be a blocker. `lethal` is the damage each blocker needs before anything may be assigned to the player in `tramplesOver`. That field is null without trample.

## Time and lost connections

Every decision has some free time. After that, it uses the time the player has saved. A player who finishes a turn without having used
saved time since their previous turn saves more. The server never ends a game by itself: when a player has no time left, the opponent may
send `CLAIM_WIN`, or go on waiting. A claim ends the whole game, with all Shahrazad subgames.

`{"yourTime": 280, "opponentsTime": 330, "freeTime": 0, "opponentConnected": false, "claimIn": 175}`

- All numbers are seconds when the message was sent. Count down in the client: `freeTime` first, and then the saved time of the player in
  `waitingFor`. `yourTime` and `opponentsTime` are what each player has saved. `freeTime` is null while the server moves on by itself.
- `claimIn` says when the opponent of the player in `waitingFor` may claim. It is 0 when they may do it now, and null while the server
  moves on by itself. If it is yours to decide, it is therefore the time you have before you can lose.
- The limits are 30 seconds free for each decision but at most 3 minutes in one turn, 5 minutes saved at the start, 30 seconds more for each quick turn, at most 10 minutes
  saved, and 3 minutes without a connection. They are house rules in `application.yml`. A refused command does not give more time.
- The clock stands still while both players are gone. The one who returns first must give the other the full 3 minutes.
- A game goes on after a restart of the server, but the login does not. If the connection cannot be opened, ask `GET /api/account`, and send
  the player to `/login` if `name` is null.
- `POST /api/account/avatar` with `{"avatar": "dawnfist"}` does the same as `SET_PROFILE`, for the login page. It answers 204, or 400.
- `GET /api/account/email` answers `{"offered": true}` if a player can give an email address on this server. Nobody has to.
- `POST /api/account/register` with `{"name": "...", "password": "...", "email": "..."}` answers 201 when the account is made. `email` can be left out. With an address,
  it answers 202 instead and sends a code there. Then `POST /api/account/confirm` with `{"name": "...", "code": "..."}` makes the account and answers 201.
  Errors have a `code` and a `message` for the player: 400 `INVALID_NAME`, `INVALID_PASSWORD` or `INVALID_EMAIL`, 403 `INVALID_CODE`, 409 `NAME_TAKEN`, `NAME_RESERVED` or
  `EMAIL_TAKEN`, 429 `TOO_MANY_MESSAGES`, and 503 `CLOSED` or `NOT_SENT`. An address that already has an account also gives 202; only its mail says so.
- `POST /api/account/forgot` with `{"email": "..."}` sends the player name and a code for a new password. It answers 204 for every address, also without an account.
- `POST /api/account/reset` with `{"name": "...", "code": "...", "password": "..."}` sets a new password with that code, or one from the owner of the server, and
  ends all logins. It answers 204, 400 `INVALID_PASSWORD`, 403 `INVALID_CODE` or 429.
- `POST /api/problem` with `{"text": "...", "client": "..."}` reports a problem. The server adds the latest game of the player, and never sends it
  back. `text` has at most 2000 characters, and `client` says which browser and version. `toldOfClaude` is true when the client has told the player that
  Claude reads the reports too, together with the owner of the server. It answers 204, or 400 `REFUSED` with a `message` to show.
- `GET /api/problems` gives the owner of the server, the player in `OS_SWE_OWNER`, the latest 100 reports as `{"problems": [...]}`, the newest first. Each has
  `at`, `player`, `text`, `client`, `game` (whether a game came with it) and `toldOfClaude`, but never the game itself. Everybody else gets 404.
- A connection that sends too many messages gets the error `TOO_MANY_MESSAGES`, and is closed with code 1013 if it goes on. More than 10 connections of
  one player are closed at once with the same code. Wait before connecting again.
- `POST /api/account/delete` with `{"password": "..."}` deletes the account of the player who is logged in, with profile and decks, and ends all
  of their logins and connections (close code 1008). It answers 204, or 403 `WRONG_PASSWORD`, 409 `BUSY` during a game, match or draft, and 429 after
  too many attempts. The body of 403 and 409 has `code` and a `message` for the player. A 403 without `code` means that the CSRF token is missing.

## Automatic tapping

A `CAST` or `USE_ABILITY` without `taps` lets the server find out what to tap. Lands can still be tapped first with `ADD_MANA`;
the mana in the pool is then spent before anything more is tapped. The server avoids, in this order: sacrificing, permanents
with a price for being tapped, making more mana than needed, and tapping what you may need for something else, such as colors for
the other cards in your hand, creatures, and permanents with other abilities.

If there is only one sensible way, the action happens at once. If there is a doubt, or if you have `fullControl`, only you get
`CONFIRM_PAYMENT`, and nothing has happened:

`{"cost": "{1}{R}", "taps": [{"cardId": ..., "mana": "R"}, ...], "sources": [{"cardId": ..., "mana": ["B", "R"]}, ...], "reasons": ["COLORS"], "keep": "R"}`

- `sources` is everything you could tap instead, with the mana to choose from.
- Send the same decision again with `taps`, either the ones you got or others from `sources`. An empty list uses only the mana pool.
- `keep` is the mana in the pool that would be left, one letter for each. Send `keep` together with `taps` to decide that yourself: what you name stays in
  the pool, and the rest of the pool and of what you tap pays. Without it, the server chooses.
- To cancel, send nothing. The question is not repeated in a snapshot.
- What you send is checked like any other action. Mana that is left over stays in the pool.

| Reason | Meaning |
|---|---|
| `COLORS` | another way leaves more of a color that a card in your hand or an ability of yours needs |
| `FLOATING` | mana that was in the pool already would be spent although a card in your hand or an ability of yours needs its color, and something else could pay instead |
| `MANA_BURN` | some mana is left over, and it costs life by the rules of this game if it is not spent |
| `OTHER_USE` | another way leaves a creature, or a permanent with another ability, untapped |
| `CONSEQUENCE` | tapping it has a price, such as the damage from City of Brass, or it does not untap |
| `SACRIFICE` | something is sacrificed |

`reasons` is empty if you are only asked because of `fullControl`. Abilities that need a choice before they make mana, and
Illusionary Mask, are never paid for or used automatically.

## Chaos Orb and Falling Star

The physical flip is replaced by a quick blackjack. This is a house rule of this game, not from the card. The view shows
it in `blackjack`: `card` (the name of the flipped card), `flipperId`, `aimIds` (what is hit if the flip succeeds), `lowestHit` (the total that is needed alone), `gentleman`, `hands` and `totals` by player,
`result` (`PLAYING`, `HIT` or `MISS`), and `real` (whether a real card is flipped instead, or has been asked for).

1. `ORB_AIM` asks the flipper what to hit: any other permanent that is not a token for Chaos Orb, and one to six creatures for Falling Star, `maximum` in the decision. It is chosen
   when the card resolves and is not a target, so nobody can respond to it. Without anything to hit there is no blackjack.
2. `ORB_GENTLEMAN` asks the player who flips. The one option means "play against the opponent", which the client should
   recommend; none means "play alone". The opponent is not asked, and plays along. A second option, which is the id of the
   flipper, means "I would like to flip a real card on my own table". `ORB_REAL` then asks the opponent, where the option means yes and none
   means no. After a no, `ORB_GENTLEMAN` is asked again without the second option. After a yes, `ORB_HIT` asks the flipper, where the option
   means that it hit and none that it missed. It is a matter of trust, and no playing cards are drawn.
   While `ORB_HIT` is asked, the flipper may send pictures from a camera as binary messages: one JPEG of at most 64,000 bytes in each, and
   about ten each second. The server passes them on to the opponent as they are, and keeps nothing. All other pictures are thrown away without an answer.
   Some may be lost on the way, so each of them must be a whole picture.
3. `ORB_DRAW`: the option means "draw a card", none means "stand". In gentleman blackjack the opponent draws afterwards.
   While somebody draws in gentleman blackjack, the other player gets `?` for each of their cards and no total. The cards
   are shown when they stand or go over 21. Alone, everything is open.
4. Alone, 15 to 21 hits. In gentleman blackjack the flipper needs at least as much as the opponent; a tie hits. Over 21 loses.
   With 21 the flipper has won, so the opponent does not draw.
   Each creature after the first makes Falling Star harder: 16 to 21 for two, 17 for three, 18 for four, 19 for five and 20 for six.
   From two creatures, the flipper needs that total in gentleman blackjack too, and at least as much as the opponent.
5. After a hit, Chaos Orb destroys the permanent, and is itself destroyed anyway. Falling Star deals 3 damage to each of the creatures, and taps those that were dealt damage.

## Shahrazad

A subgame is played on a table of its own. After `SUBGAME_BEGAN` or `SUBGAME_ENDED` the whole view is another one, so
draw it again from the view instead of animating the difference. These updates have no `CARD_MOVED`. Card ids stay the same.

- The opening hands are settled as in any game, with `phase` `OPENING_HANDS`.
- `CONCEDE` only gives up the innermost game. `phase` is not `FINISHED` until the outermost game is over.
- `SUBGAME_LOST` tells who did not win. The loss of life follows from the view.

## Automatic passing

The server passes for you when you have nothing to do:

- With an empty stack `stopMode` says where you are asked, but only if you could play something, counting lands you have not tapped yet:

  | `stopMode` | Your own turn | The opponent's turn |
  |---|---|---|
  | `EVERY_PHASE` | upkeep, draw, both main phases, after attackers, after blockers, end step | the same, and the beginning of combat |
  | `ARENA_STYLE` (used from the start) | both main phases, after attackers, after blockers | beginning of combat, after attackers, after blockers, end step |

  `ARENA_STYLE` also asks you in the step before a draw step or an end step in which one of the opponent's cards will trigger, such as Howling Mine.

- Only making mana does not count as playing something. Making Mishra's Factory a creature counts only when it could attack or block and something else can pay for it.
- With both modes you are asked in the beginning of your own combat while you could still make something a creature and attack with it, such as Mishra's Factory. Without an attacker the rest of the combat is skipped.
- You are always asked when you come to your own first main phase, also when you have nothing to play, unless you have passed the turn. After you have done something there, you are asked again only if you can do more. Otherwise the game goes on to the attack.
- With `EVERY_PHASE` you are always asked in your own second main phase, also when you have nothing to play, unless you have passed the turn.
- You are asked when the opponent's spell or ability is on the stack and you could respond. Your own spells resolve without asking you.
- You are always asked while you have unspent mana and the stack is empty.
- Attackers, blockers, discards and other choices are never made for you, unless there is only one possible answer.

A player can change this:

| Wish | Message |
|---|---|
| Pass the rest of the turn, but ask me if I can respond to the opponent | `DECIDE` with `{"action": "PASS_TURN"}` |
| Pass the rest of the turn whatever happens | `DECIDE` with `{"action": "PASS_TURN_NO_RESPONSES"}` |
| Stop mode, stops, holding priority, full control | `SET_AUTOMATION` |

```json
{"stops": {"ownTurnStops": ["UPKEEP"], "opponentTurnStops": ["BEGIN_COMBAT"], "holdPriorityAfterAction": false}, "fullControl": false, "stopMode": "ARENA_STYLE"}
```

- Send all the fields; without `stopMode` it becomes `ARENA_STYLE`. The settings replace the earlier ones and last for this game, so send them again when a new game starts.
- A stop asks you in that step even if you have nothing to play. `holdPriorityAfterAction` asks you before your own spell resolves. `fullControl` asks you every time you have priority.
- Passing the turn ends when you choose to do something else, or with the turn. You still choose blockers. If it is your own turn, you do not attack.
- Suggested keys, as in Arena: Space for `PASS`, Enter for `PASS_TURN`, Shift+Enter for `PASS_TURN_NO_RESPONSES`, Ctrl for full control.

## Events

`events` describe what happened, in the order to animate them. The view is the final result.

| `type` | Fields |
|---|---|
| `CARD_MOVED` | `playerId` (owner), `cardId`, `from`, `to` |
| `DAMAGE_DEALT` | `cardId` (source), `targetId` (creature or player), `amount` |
| `MANA_REPEATED` | `playerId`, `cardId`, `amount`: the mana the player made by using the permanent again and again |
| `MANA_BURNED` | `playerId`, `amount`: the life the player lost for unspent mana. It is followed by `LIFE_CHANGED` |
| `LIFE_CHANGED` | `playerId`, `amount` (negative for a loss) |
| `TAPPED`, `UNTAPPED` | `cardId` |
| `SPELL_CAST`, `ABILITY_ACTIVATED`, `BLOCKER_DECLARED` | `cardId`, `targetId` |
| `STEP_BEGAN` | `playerId` (active player), `step` |
| `CARD_REVEALED`, `TURNED_FACE_UP` | `playerId`, `cardId`, `name` |
| `COIN_FLIPPED` | `playerId`, `amount` (1 for heads, which is also winning the flip) |
| `SUBGAME_BEGAN`, `SUBGAME_LOST`, `SUBGAME_ENDED` | `playerId`; see "Shahrazad" |

- Animate card movement from `CARD_MOVED` only. `CARD_DRAWN`, `CARD_DISCARDED`, `LAND_PLAYED` and similar events give the reason for a move, not another move.
- A creature that is cast face down gets a new `cardId`, so that nobody can recognise it. Its owner gets `CARD_MOVED` with the old id, which is then gone, and the opponent with the new one.
- `HAND_AND_GRAVEYARD_SHUFFLED` (Timetwister) is followed by `CARD_MOVED` for every card that went into the library and every card drawn, even if the same card was drawn again.
- `cardId` is null when you may not know the card, for example when the opponent draws.
- Ignore event types you do not know. The other types are in `EngineEvent.EventType`.
- Every update has its own events. Animate the updates one after another. Within one update, changes of life, tapping and zones are listed after the engine's own events, not between them.

## The television channel

`GET /api/tv` needs no login. It answers `{"frames": [...]}`: the frame that is shown now and the ones after it, or with `?after=<number>` those after the frame with that number. It answers 404 when the channel is turned off. Ask again every second or two, and show each frame for its `millis`.

- A frame of a game has the `view` as above without what is about one player's decisions, the `hands` and `decks` of both players in the order of `view.players`, and the `events` since the last one.
- A frame with `results` has `decks`, `wins` and `games`. `wins[a][b]` is how often deck `a` has beaten deck `b`.

## Trying it on one computer

Start the server and create two accounts at `/login`. Use two different browsers, or open `http://localhost:8080`
for one player and `http://127.0.0.1:8080` for the other; they have separate logins. If the page is not opened from
port 8080, set `OS_SWE_ALLOWED_ORIGINS` to its address.
