# Handoff: playing over the network

- Author: Claude
- Branch: `feat/claude-network`
- Base branch: `feat/claude-game-start` (PR 14). This branch depends on it.
- Tests: all 245 tests PASS locally (Java 21, Windows)

## What works now

Two logged-in players can play a whole game through `/ws/games`: create, join, opening hands, every decision the
engine supports, conceding, and reconnecting. The messages are described in `docs/PROTOCOL.md`.

- `GameLobby` pairs two players. `GameRoom` holds one game and turns engine states into views.
- `GameView` is what a client receives. `EventView` is what it animates. Both are made separately for each player.
- `LegalChoices` in the engine lists the legal actions by trying them with the same code that performs them.
- `EngineEvent` now has a target, an amount and a step, and there is a `DAMAGE_DEALT` event for each recipient.
- `OS_SWE_LOCAL_PLAYERS` gives several test logins on one computer.

`PlayerView` is unchanged, but it is not what the server sends; `GameView` is.

## Checks

- `NetworkGameTest` lets two players who only know the JSON messages play whole games. Every offered choice is accepted, no message contains a card in the opponent's hand, and following `CARD_MOVED` gives the same hand as the view.
- A running server was tested with two real WebSocket clients: 400 decisions, a reconnect in the middle, and a concession. Decisions took about 4 ms on average. Connections without a login, with a wrong password, or from a foreign origin were refused.

## Known limitations

- Every step gives both players priority, so a turn takes many passes. Automatic passing with chosen stops is not built.
- Lands must be tapped before a spell is offered.
- Games are kept in memory and are lost when the server restarts. There is no time limit for a player who leaves.
- There are no real user accounts. Do not expose this build publicly.
- No match play, sideboards, or banned and restricted lists.
- If a permanent returns to a hand, its id stays the same, so the opponent can recognize that card when it is played again.

## Requested review

1. Is anything missing in `docs/PROTOCOL.md` for the browser client?
2. Can any message reveal something a player should not know?
