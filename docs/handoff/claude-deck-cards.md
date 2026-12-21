# Handoff: the cards of two whole decks

- Author: Claude
- Branch: `feat/claude-deck-cards`
- Base branch: `feat/claude-playable` (PR 20)

## What works now

The engine knows 119 cards. Two complete decks of the project owner, 65 and 69 cards, can be played against each other.
Names, costs, types and Oracle texts come from the Scryfall bulk data that
`feat/scryfall-alpha-the-dark-inventory` was built from.

- First part: Demonic Tutor, Library of Alexandria, Mana Drain, Regrowth, Serra Angel, Strip Mine, Time Walk,
  Timetwister and Underworld Dreams.
- Second part: Badlands, Balance, Bayou, Black Vise, Chaos Orb, City in a Bottle, City of Brass, Copy Artifact, Fellwar
  Stone, Fireball, Jayemdae Tome, Maze of Ith, Mishra's Factory, Paralyze, Recall, Stasis, Taiga, The Abyss, Tundra,
  Underground Sea and Wheel of Fortune.

## How it works

- `Scheduled` in `GameState` holds what spells have set up for later, and what a paused game waits for.
- `PausedEffects` carries out spells and abilities that need choices while they resolve. The object stays on the stack.
- `ActivatedAbility` describes activated abilities as data, for example `activated:4_tap::draw:1:`. A permanent can have several.
- `TriggeredAbilities` holds the triggers. City in a Bottle triggers on the state of the table (CR 603.8).
- A copy made by Copy Artifact has its own card definition and becomes Copy Artifact again when it leaves the battlefield.
- `Blackjack` is the house rule for Chaos Orb. The project owner decided it on 2026-12-21; it is not from any rules text.
- `LegalChoices.canAct` tries one mana pool for each cost instead of all of them. With twelve sources of several
  colors it went from about 2000 ms to 13 ms on the development computer. A test compares it with the slow way.
- `GameState.withScheduled` did not raise the revision, so a game that began to wait for a choice looked unchanged. It does now.

## Changes for the browser client

- New decision kinds, `LegalAction.maximumTargets`, `ability` and `text`, `PlayerDecision.ability` and `moreTargets`, and
  `GameView.blackjack`. All are described in `docs/PROTOCOL.md`.
- `CardView.typeLine` includes types a permanent has gained, such as Mishra's Factory as a creature.
- `js/app.js` got the smallest changes that make these choices possible. The look is unchanged.

## Known limitations

- A player with several different triggers at the same time cannot choose their order. It is always the same.
- Fireball needs at least one target.
- An any-color source counts as one mana when the server decides if a cost can be paid.
- Banned and restricted lists are not checked.
- The client changes have no automated test, because the project has no JavaScript test setup.

## Requested review

- The rules of each card in `DeckCardsTest`.
- Please take the new choices into the new design. Gentleman blackjack should be the recommended button.
