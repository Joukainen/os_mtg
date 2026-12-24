# Handoff: card catalog

- Author: Claude; the ability keys for 72 of the cards are by ChatGPT (PR 8 and PR 10)
- Branch: `feat/claude-card-catalog`
- Base branch: `feat/claude-until-end-of-turn` (PR 11). This branch depends on it.
- Contains merges of `feat/chatgpt-ability-keys` (PR 8) and `feat/chatgpt-creature-keys` (PR 10). Those branches are unchanged.
- Tests: `mvn verify` PASS locally (Java 21, Windows), 216 tests

## What works now

`CardCatalog.load()` reads 89 cards from `src/main/resources/cards` and gives the engine complete `CardDefinition`s:
84 spells and creatures and the five basic lands. Nothing is fetched from the network.

| File | Content |
|---|---|
| `card-data.json` | Oracle ID, cost, types, colors, power and toughness |
| `ability-keys.json` | 32 cards from PR 8 |
| `creature-ability-keys.json` | 40 creatures from PR 10 |
| `until-end-of-turn-ability-keys.json` | the 12 cards listed in PR 11 |
| `basic-land-ability-keys.json` | the five basic lands; their mana ability comes from the land type |

Loading fails if a card is in only one kind of file, is listed twice, or has a misspelled field.

To add a card: add one entry to `card-data.json` and one to a key file. A new key file must be added to `KEY_FILES`.

## Checks

- All rules texts were compared with Scryfall on December 21, 2026: no differences. The reminder text that was missing for eight creatures in PR 10 is added here.
- Every spell and creature is cast and resolved by the engine, one at a time, in `everySpellCanBeCastAndResolves`.
- Random decks of real cards play whole games. A longer run of 40 games ended without errors and played 82 of the 84 cards.

## Defect fixed

Activating Relic Barrier without a target threw a `NullPointerException`. It is now rejected like any other
illegal action. Test: `relicBarrierWithoutATargetIsRejected`.

## Known limitations

- `card-data.json` contains Scryfall-derived facts (no images). `README.md` lists Scryfall data and licensing review as a separate milestone, so the project owner should decide on it before distribution.
- There is no deck format, shuffling, opening hand or mulligan in the engine yet. The tests set up their own games.
- The server does not use the catalog yet.

## Requested review

1. Does any card behave differently from its rules text? The keys are the most likely place for such errors.
2. For new card files: do they load, and do the tests in `CardCatalogTest` pass?
