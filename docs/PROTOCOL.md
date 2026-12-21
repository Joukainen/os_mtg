# Client protocol

The client connects to `/ws/games` with a logged-in session and exchanges JSON text messages. The server decides
everything: it tells the client which choices exist, and the client answers with one of them. All ids are UUID strings.

## Client to server

```json
{"type": "DECIDE", "commandId": "<new UUID>", "gameId": "<UUID>", "expectedRevision": 1042, "payload": {"action": "PASS"}}
```

| `type` | Needs | Answer |
|---|---|---|
| `PING` | | `PONG` |
| `CREATE_GAME` | `payload: {"deck": {"Mountain": 20, ...}}` | `GAME_CREATED` with the `gameId` to give to the opponent |
| `JOIN_GAME` | `gameId` and a deck payload | `GAME_UPDATE` to both players |
| `SYNC` | | `GAME_SNAPSHOT`, `GAME_CREATED` (still waiting for an opponent) or `NO_GAME` |
| `DECIDE` | `gameId`, `expectedRevision` and a decision | `GAME_UPDATE` to both players |
| `SET_AUTOMATION` | `gameId` and settings, see "Automatic passing" | `GAME_SNAPSHOT` to you |
| `CONCEDE` | `gameId` | `GAME_UPDATE` to both players |

Leave out fields that are not used, or send null. Unknown fields are rejected.

## Server to client

| `type` | `payload` |
|---|---|
| `GAME_UPDATE` | `{"view": ..., "events": [...]}` |
| `GAME_SNAPSHOT` | `{"view": ...}` |
| `ERROR` | none; see `code` and `message` |

- A `GAME_UPDATE` with your own `commandId` means that your command was accepted. One command can give several updates with the same `commandId`. For the opponent's commands `commandId` is null.
- An `ERROR` with your `commandId` means that nothing changed. Codes: `ILLEGAL_ACTION`, `STALE_REVISION`, `INVALID_PAYLOAD`, `INVALID_COMMAND`, `INVALID_JSON`, `UNKNOWN_COMMAND`, `UNAUTHENTICATED`, `INTERNAL_ERROR`.
- Send `SYNC` after connecting, after reconnecting, and after `STALE_REVISION`. Ignore a view with a lower `revision` than the one you have in the same `gameId`.

## The view

The exact fields are in `GameView.java`. The most important ones:

- `you`, `players` (you first), `hand`, `stack` (the last object resolves first), `attacks`, `activePlayer`, `step`, `turn`.
- `phase`: `OPENING_HANDS`, `PLAYING` or `FINISHED`. `winner` is null for a draw.
- `waitingFor`: the player who must act. `decision` is null when that is not you. Both are null while the server passes for a player; the next update follows at once.
- `blackjack`: the latest Chaos Orb flip of this turn, or null. Both players see it. See "Chaos Orb".
- `automation`: your settings for automatic passing. The opponent never sees them.
- Cards have a stable `id` for the whole game. Use it as the key of the card element.
- Cards in the opponent's hand and in libraries are never sent, only their number. The exception is `decision.cards` while you search your own library.

## Decisions

`decision.kind` says what to ask the player, and which `action` answers it:

| `kind` | Use | Answer |
|---|---|---|
| `KEEP_OR_MULLIGAN` | | `{"action": "KEEP"}` or `{"action": "MULLIGAN"}` |
| `PUT_ON_BOTTOM` | choose `minimum` of `options` | `{"action": "PUT_ON_BOTTOM", "cards": [...]}`; the last card ends up lowest |
| `PRIORITY` | `actions` | `{"action": "PASS"}` or one of the actions below |
| `DECLARE_ATTACKERS`, `DISCARD_TO_HAND_SIZE`, `LEGEND_RULE`, `UNTAP_ONE_LAND` | choose `minimum` to `maximum` of `options` | `{"action": "CHOOSE", "cards": [...]}` |
| `SEARCH_LIBRARY` | choose one of `options`; `cards` shows them, sorted by name | `{"action": "CHOOSE", "cards": [...]}` |
| `PAY_COST` | choose one of `options` to pay for the ability on top of the stack, or none to refuse. An option is a permanent to tap, or the source of the ability, which means the mana pool. The question comes again until the cost is covered | `{"action": "CHOOSE", "cards": [...]}` |
| `CHOOSE_UPKEEP_TARGET` | choose the creature The Abyss destroys | `{"action": "CHOOSE", "cards": [...]}` |
| `COPY_ARTIFACT` | choose the artifact to copy, or none | `{"action": "CHOOSE", "cards": [...]}` |
| `SACRIFICE_LANDS`, `DISCARD_CARDS`, `SACRIFICE_CREATURES` | choose what to lose to Balance; `DISCARD_CARDS` is also used by Recall | `{"action": "CHOOSE", "cards": [...]}` |
| `RETURN_TO_HAND` | choose cards in your graveyard | `{"action": "CHOOSE", "cards": [...]}` |
| `ORB_GENTLEMAN`, `ORB_DRAW`, `ORB_HIT` | see "Chaos Orb" | `{"action": "CHOOSE", "cards": [...]}` |
| `DECLARE_BLOCKERS` | `blocks`: attackers by possible blocker | `{"action": "BLOCK", "blocks": {"<blocker>": "<attacker>"}}` |
| `ASSIGN_COMBAT_DAMAGE` | `divisions` | `{"action": "ASSIGN_DAMAGE", "damage": {"<attacker>": {"<recipient>": 2}}}` |

For `PRIORITY`, each entry in `actions` can be sent back as it is described:

| `kind` | Answer |
|---|---|
| `PLAY_LAND` | `{"action": "PLAY_LAND", "cardId": ...}` |
| `ADD_MANA` | `{"action": "ADD_MANA", "cardId": ..., "mana": ...}` |
| `CAST` | `{"action": "CAST", "cardId": ..., "targetId": ..., "x": ..., "moreTargets": [...]}` |
| `USE_ABILITY` | `{"action": "USE_ABILITY", "cardId": ..., "ability": ..., "targetId": ...}` |

- Send a `targetId` from `targets` if that list is not empty. A target can be a player, a permanent, an object on the stack or a card in a graveyard. Send `x` from 0 to `maximumX` if it is not null.
- `CAST` is only offered when the mana is already in the pool, so lands must be tapped first. The server picks the payment; `mana`, for example `"RRC"`, chooses it exactly.
- A permanent can have several abilities, one action for each. Send back `ability` as it is; `text` is the rules text to show.
- `maximumTargets` is above 1 for Fireball. Send the first target as `targetId` and the others as `moreTargets`. Each target after the first makes the highest `x` one lower.
- In a division, `power` must be dealt in full. `lethal` is the damage each blocker needs before anything may be assigned to the player in `tramplesOver`. That field is null without trample.

## Chaos Orb

The physical flip is replaced by a quick blackjack. This is a house rule of this game, not from the card. The view shows
it in `blackjack`: `flipperId`, `gentleman`, `hands` and `totals` by player, and `result` (`PLAYING`, `HIT` or `MISS`).

1. `ORB_GENTLEMAN` asks the player who flips. The one option means "play against the opponent", which the client should
   recommend; none means "play alone". If they choose the option, the opponent gets the same question and must also agree.
2. `ORB_DRAW`: the option means "draw a card", none means "stand". In gentleman blackjack the opponent draws afterwards.
3. Alone, 16 to 21 hits. In gentleman blackjack the flipper must beat the opponent; a tie misses. Over 21 loses.
4. `ORB_HIT` asks the flipper for the permanent to destroy. Chaos Orb itself is destroyed anyway.

## Automatic passing

The server passes for you when you have nothing to do, in the style of MTG Arena:

- With an empty stack you are asked in your main phases, after blockers are declared, when the opponent attacks, and in the opponent's end step. You are asked only if you could play something, counting lands you have not tapped yet.
- You are asked when the opponent's spell or ability is on the stack and you could respond. Your own spells resolve without asking you.
- You are always asked while you have unspent mana and the stack is empty.
- Attackers, blockers, discards and other choices are never made for you, unless there is only one possible answer.

A player can change this:

| Wish | Message |
|---|---|
| Pass the rest of the turn, but ask me if I can respond to the opponent | `DECIDE` with `{"action": "PASS_TURN"}` |
| Pass the rest of the turn whatever happens | `DECIDE` with `{"action": "PASS_TURN_NO_RESPONSES"}` |
| Stops, holding priority, full control | `SET_AUTOMATION` |

```json
{"stops": {"ownTurnStops": ["UPKEEP"], "opponentTurnStops": ["BEGIN_COMBAT"], "holdPriorityAfterAction": false}, "fullControl": false}
```

- Send all the fields. The settings replace the earlier ones and last for this game, so send them again when a new game starts.
- A stop asks you in that step even if you have nothing to play. `holdPriorityAfterAction` asks you before your own spell resolves. `fullControl` asks you every time you have priority.
- Passing the turn ends when you choose to do something else, or with the turn. You still choose blockers. If it is your own turn, you do not attack.
- Suggested keys, as in Arena: Space for `PASS`, Enter for `PASS_TURN`, Shift+Enter for `PASS_TURN_NO_RESPONSES`, Ctrl for full control.

## Events

`events` describe what happened, in the order to animate them. The view is the final result.

| `type` | Fields |
|---|---|
| `CARD_MOVED` | `playerId` (owner), `cardId`, `from`, `to` |
| `DAMAGE_DEALT` | `cardId` (source), `targetId` (creature or player), `amount` |
| `LIFE_CHANGED` | `playerId`, `amount` (negative for a loss) |
| `TAPPED`, `UNTAPPED` | `cardId` |
| `SPELL_CAST`, `ABILITY_ACTIVATED`, `BLOCKER_DECLARED` | `cardId`, `targetId` |
| `STEP_BEGAN` | `playerId` (active player), `step` |

- Animate card movement from `CARD_MOVED` only. `CARD_DRAWN`, `CARD_DISCARDED`, `LAND_PLAYED` and similar events give the reason for a move, not another move.
- `HAND_AND_GRAVEYARD_SHUFFLED` (Timetwister) is followed by `CARD_MOVED` for every card that went into the library and every card drawn, even if the same card was drawn again.
- `cardId` is null when you may not know the card, for example when the opponent draws.
- Ignore event types you do not know. The other types are in `EngineEvent.EventType`.
- Every update has its own events. Animate the updates one after another. Within one update, changes of life, tapping and zones are listed after the engine's own events, not between them.

## Trying it on one computer

Start the server and create two accounts at `/login`. Use two different browsers, or open `http://localhost:8080`
for one player and `http://127.0.0.1:8080` for the other; they have separate logins. If the page is not opened from
port 8080, set `OS_SWE_ALLOWED_ORIGINS` to its address.
