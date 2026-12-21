# Handoff: nine more cards

- Author: Claude
- Branch: `feat/claude-deck-cards`
- Base branch: `feat/claude-playable` (PR 20)

## What works now

Demonic Tutor, Library of Alexandria, Mana Drain, Regrowth, Serra Angel, Strip Mine, Time Walk, Timetwister and
Underworld Dreams can be played, so the engine knows 98 cards. Names, costs, types and Oracle texts come from the
Scryfall bulk data that `feat/scryfall-alpha-the-dark-inventory` was built from.

## How it works

- `Scheduled` in `GameState` holds what spells have set up for later: extra turns, delayed mana, and who is searching.
- `ActivatedAbility` describes abilities with `{T}` in the cost as data, for example `activated:tap_sacrifice::destroy::land`.
- `TriggeredAbilities` holds Underworld Dreams and the delayed ability of Mana Drain. Both use the stack.
- Demonic Tutor stays on the stack while the player chooses. The library is offered sorted by name, so that its order
  is not revealed.
- After Timetwister every hand card is shown going to the library and every new one coming out. The opponent cannot see
  which cards were drawn again.

## Changes for the browser client

- New decision `SEARCH_LIBRARY`, with the cards in the new field `decision.cards`. See `docs/PROTOCOL.md`.
- `USE_ABILITY` can now have an empty `targets` list (Library of Alexandria).
- `CAST` can target a card in a graveyard (Regrowth).
- `js/app.js` got the smallest changes that make these choices possible. The look is unchanged.
- The deck list field grows with the list, counts the cards, and selects the example list when it is clicked.

## Known limitations

- A player with several different triggers at the same time cannot choose their order. It is always the same.
- A permanent can have only one activated ability besides its mana abilities.
- Banned and restricted lists are not checked.
- The client changes have no automated test, because the project has no JavaScript test setup.

## Requested review

- The rules of each card in `DeckCardsTest`.
- Please take `SEARCH_LIBRARY` and the graveyard targets into the new design.
