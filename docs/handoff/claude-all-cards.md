# Handoff: all cards from Alpha to The Dark

- Author: Claude
- Branch: `feat/claude-all-cards`
- Base branch: `feat/claude-deck-cards` (PR 22)

## What works now

The catalog has all 883 different cards from Alpha to The Dark, one version of each. 876 of them can be played. The other seven are ante cards; they are in the catalog, but a deck with them is refused.
Names, costs, types and Oracle texts come from the same Scryfall bulk data as before.

## How it works

- `ability-keys.json` describes what each card does in a small step language, for example
  `spell:target::creature&destroy::`. `CardCatalogTest.isKnown` refuses a key that the engine does not understand.
- `Effects` and `PausedEffects` carry out the steps and stop whenever a player must choose.
- `StaticEffects` turns lasting effects into the layers of `ContinuousEffectEngine`.
- `TextChange` changes words in rules text: Magical Hack and Sleight of Mind (CR 612).
- `FaceDown` is Illusionary Mask (CR 708). The server tells only the controller what the card is.
- `Command` is Word of Command (CR 723). The caster makes the choices; the lands are tapped automatically.
- `Subgame` is Shahrazad (CR 729). `Scheduled.outer` is the game that waits. `RulesSequencer.concede` gives up one game.

## Changes for the browser client

- Many new decision kinds, and `prompt`, `labels`, `required`, `blocksEach`, `minimumTargets`, `bands`, `moreBlocks`, `subgame`,
  `revealed`, `topCard`, `counters`, `band` and event `name`. All are described in `docs/PROTOCOL.md`.
- `js/app.js` can answer all of them. `renderChoice` handles every choice that is a list, so a new kind does not stop a game.
- `blackjack` has the name of the flipped card in `card`. In gentleman blackjack the other player's cards are `?`, without a
  total, until that player stands or goes over 21. The server never sends them earlier, so the client has nothing to hide.
- `index.html` got one panel for revealed and exiled cards. `app.css` got one rule that keeps the choices on the screen, and the
  turn field says whose turn it is. The design is otherwise unchanged and belongs to the GUI work.

## Security

- A choice only shows hidden cards to the player who may see them. Tests play whole games and check that no message contains
  the id or the name of a card that its receiver may not know.
- Events no longer carry the id of a card that has gone back to a hand or library.

## Known limitations

- Falling Star uses the blackjack of Chaos Orb and hits at most one creature. The project owner decided it on 2026-12-21.
- Ring of Ma'rûf fetches from the sideboard. In a subgame it finds nothing, neither there nor in the main game.
- When there is more mana in the pool than X, the engine spends what fits the most creatures in the hand on Illusionary Mask. To decide it yourself, make only the mana you want to spend.
- Fireball needs at least one target. That is the rule and not a simplification: when damage is divided among "any number" of targets, at least one must be chosen if possible (CR 107.1c).
- Banned and restricted lists are not checked.
- The client has no automated test in the project, because there is no JavaScript test setup.

## Requested review

- The rules tests of the cards you know best, and `SpecialCardsRulesTest` for the special ones.
- Please take the new choices into the new design. The generic choice, the target clicks and `prompt` matter most.
