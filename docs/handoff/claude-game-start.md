# Handoff: starting a game

- Author: Claude
- Branch: `feat/claude-game-start`
- Base branch: `feat/claude-card-catalog` (PR 12). This branch depends on it.
- Tests: `mvn verify` PASS locally (Java 21, Windows), 239 tests

## What works now

A game can be started from two real decks:

1. `Deck.of(catalog, Map.of("Mountain", 20, ...))` checks the general deck rules (CR 100.2a): at least 60 cards, and at most four copies of any card that is not a basic land.
2. `new GameSetup(random)` starts the game. Use `SecureRandom` on the server. `flipCoin` picks the starting player, or the caller passes the player chosen in another way (CR 103.1).
3. `deal` shuffles both decks and gives each player seven cards.
4. `pendingDecision` tells who must decide, and what: `KEEP_OR_MULLIGAN` or `PUT_ON_BOTTOM`. The answers are `keep`, `mulligan` and `putOnBottom`.
5. `finish` returns the state for `RulesSequencer.start`. It refuses while a decision remains.

Mulligans follow CR 103.5 with one house rule. The starting player declares first, nobody gets a new hand before both have
declared, and each mulligan draws seven cards. The house rule, decided by the project owner on 2026-12-21: the player sees
the seven cards and chooses to keep or mulligan first, and puts one card for each mulligan on the bottom only after keeping.
The starting player's first draw step was already skipped by the sequencer.

`GameOpening.table()` is an ordinary `GameState`, so `PlayerViewFactory` can show the opening hands without revealing the opponent's cards.

## Browser files without a login

`SecurityConfiguration` lets anyone load `/`, `/index.html`, `/css/**` and `/js/**` with GET. `/actuator/health` stays
public as before. Everything else, including `/ws/games`, still requires a login. The client files must be in these paths.
The development login itself is unchanged, so do not expose this build publicly.

## For the client and network work

- `CARD_DRAWN` and `CARD_PUT_ON_BOTTOM` events contain a card id. The network layer must hide it from the opponent.
- `GameOpening` is separate from `GameState`. The server must keep it until the opening hands are settled.

## Known limitations

- **Not verified:** which mulligan rule Swedish Old School events use. The game uses the project owner's rule above.
- Banned and restricted lists, sideboards and best-of-three matches are not implemented.
- The server does not start games yet. That is the next step.
