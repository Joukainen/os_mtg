# Premodern: sources, counts and a plan

Status on 2026-12-27: steps 0, 1 and 2 of [the order](#the-order) are built, so Sligh, Goblins and Stiflenought can be played. Premodern is closed unless the server is started with `OS_SWE_PREMODERN_PLAYERS`, for some accounts only, or `OS_SWE_PREMODERN=true`, for everybody. The counts below are from before step 1.

"Uverifisert" marks what could not be confirmed at its source.

## What the format is

| Fact | Source |
|---|---|
| A constructed format made by its community in 2012. Martin Berlin keeps the banned list. | [premodernmagic.com/rules](https://premodernmagic.com/rules), read 2026-12-27; the page has no date |
| The 29 sets from Fourth Edition to Scourge, listed below. Portal and promo cards are not in it. | the same |
| Later and earlier printings of the same cards are recommended as legal. | the same |
| The game is played by today's rules and today's Oracle text. | the same, and [Why Premodern uses contemporary rules](https://premodernmagic.com/blog/why-premodern-uses-contemporary-rules/), 2019-04-08 |
| 33 cards are banned. No card is restricted. | the same page, `#ban-list` |

Legal sets, with Scryfall's codes: 4ED, ICE, CHR, HML, ALL, MIR, VIS, 5ED, WTH, TMP, STH, EXO, USG, ULG, 6ED, UDS, MMQ, NEM, PCY, INV, PLS, 7ED, APC, ODY, TOR, JUD, ONS, LGN, SCG. The official page writes NMS for Nemesis.

### The banned list

Amulet of Quoz, Balance, Brainstorm, Bronze Tablet, Channel, Demonic Consultation, Earthcraft, Entomb, Flash, Force of Will, Goblin Recruiter, Grim Monolith, Jeweled Bird, Land Tax, Mana Vault, Memory Jar, Mind Twist, Mind's Desire, Mystical Tutor, Necropotence, Parallax Tide, Rebirth, Strip Mine, Tempest Efreet, Tendrils of Agony, Time Spiral, Timmerian Fiends, Tolarian Academy, Vampiric Tutor, Windfall, Worldgorger Dragon, Yawgmoth's Bargain, Yawgmoth's Will.

The changes that were read:

| Date | Change |
|---|---|
| [2026-01-18](https://premodernmagic.com/blog/ban-list-update-2026/) | Parallax Tide banned |
| [2023-07-15](https://premodernmagic.com/blog/ban-list-update-2023/) | Land Tax banned |
| [2022-10-05](https://premodernmagic.com/blog/ban-list-update-2022/) | Show and Tell unbanned, in effect from 2022-10-03 |
| [2019-08-20](https://premodernmagic.com/blog/ban-list-update-2019/) | Yawgmoth's Bargain banned, Frantic Search unbanned, no watch list any more |
| [2018-06-25](https://premodernmagic.com/blog/ban-list-update-june-2018/) | Land Tax unbanned |

Scryfall marks exactly the same 5,408 cards as Premodern, and the same 33 as banned. The two sources were compared card by card, with no differences.

### What follows from today's rules

The page does not spell these out. They follow from playing by the current Comprehensive Rules, which the engine already does:

- No mana burn, and no damage on the stack.
- The current mulligan, as in the game today. The post of 2023 also speaks of the newer mulligan as part of the format.
- At least 60 cards, a sideboard of at most 15, and at most four copies except basic lands (CR 100.2a, 100.4a). All 17 decks in the [official gallery](https://premodernmagic.com/decks) have 60 and 15.

Uverifisert:

- Whether tournaments have rules of their own about time, slow play or open deck lists. The page has nothing about it.
- The list of Magic Online. Only the official page and Scryfall were read.
- Scryfall's own pages about its data refuse automated reading, so they were not read again. What the project knows about them is in the repository from before. A person should read them before anything new is published.

## The cards

Counted on 2026-12-27 from Scryfall's bulk file `default_cards` of 2026-12-26.

| Group | Cards | What it means |
|---|---|---|
| ready | 499 | The game has the card today |
| familiar | 538 | Every sentence on it, apart from numbers, colors, types and names, is on a card that the game has. Mostly data |
| sentence | 3,507 | Needs none of the mechanics below, but has at least one sentence that is new here |
| mechanic | 864 | Needs at least one mechanic that the engine lacks |
| All | 5,408 | 33 of them banned, 10 of those ready |

**This is an estimate of the work, made from the words on the cards.** It does not say that a card would be correct. "Sentence" is a wide group. "When this creature enters, you gain 4 life" is new as a sentence, but needs only building blocks that exist; Humility needs real work. Nobody has gone through the 3,507 one by one.

### The mechanics

"Alone" is how many cards need nothing else from the table, so building that one mechanic removes their last named obstacle. A card can be in several rows. The size is my own judgment: S is a rule in one place, M touches casting, zones or combat, L touches how the whole game works.

| Mechanic | Cards | Alone | Size | What the engine has to build on |
|---|---|---|---|---|
| cycling | 104 | 104 | M | No card has an ability in the hand today, so that is new. Costs and drawing exist. Includes landcycling |
| morph | 94 | 87 | L | `FaceDown` exists for Illusionary Mask. New: casting face down for {3}, turning up as a special action, and what each player may see |
| threshold | 84 | 81 | S | Conditions and `grave=` exist |
| kicker | 64 | 62 | M | Casting has a `mode`. New: optional costs, and remembering them on the permanent |
| alternative cost | 57 | 47 | M | The same `mode`, and costs that are not mana exist |
| cumulative upkeep | 57 | 57 | S | Upkeep costs and counters exist |
| flashback | 52 | 47 | M | New: casting from the graveyard |
| choose a creature type | 45 | 31 | S | Colors and names can be chosen already |
| echo | 34 | 33 | S | Upkeep costs exist |
| phasing | 32 | 31 | M | Oubliette can phase a creature out already. New: other permanents, and phasing in and out before untapping |
| buyback | 28 | 28 | M | An optional cost, and another zone when the spell resolves |
| divided as you choose | 25 | 15 | S | Only even division exists for spells |
| shadow | 24 | 24 | S | Rules for who can block exist |
| flash | 22 | 19 | S | When a spell can be cast |
| change creature types | 21 | 9 | M | `TextChange` and layers exist |
| domain | 20 | 20 | S | An amount |
| fading | 17 | 17 | S | Counters and upkeep triggers exist |
| flanking | 17 | 16 | S | A trigger when blocked |
| play from another zone | 15 | 11 | M | As flashback |
| storm | 12 | 11 | M | The game already remembers every spell cast this turn, and can copy spells |
| madness | 10 | 9 | M | Discarding would have to go by exile |
| split card | 10 | 9 | M | New: one card with two names and costs |
| cannot be countered | 10 | 9 | S | |
| amplify | 9 | 8 | S | |
| two piles | 9 | 9 | S | Piles exist for combat |
| copy a spell or ability | 9 | 8 | M | Copying spells exists |
| provoke | 8 | 7 | S | |
| from outside the game | 5 | 5 | M | The sideboard would have to follow the deck into the game |
| scry or surveil | 4 | 4 | S | |
| additional phase | 3 | 2 | M | |
| double strike | 3 | 2 | S | A second round of combat damage exists for first strike |
| menace | 3 | 3 | S | |

A few single cards will be harder than any row here, such as Humility, Volrath's Shapeshifter and Opalescence. They should wait until somebody misses them.

## What can be used as it is

- Turns, priority, the stack, triggers, layers, replacement effects, combat, state-based actions and the current mulligan.
- The way cards are written: `ability-keys.json` holds small steps, and most cards need no Java. 58 of today's 883 cards use a rule of their own (`unique`).
- Rooms, matches, sideboarding, saved games, the clock, watching, automatic passing and tapping, the stack and the table in the client.
- `Ruleset` and `Terms`, so players can agree on Premodern the way they agree on Atlantic today.

## What must change in shared code

These came before the first new card, and are built. [What is built](#what-is-built) says how.

1. **"In the game" must stop meaning "legal in Old School".** Today `Deck` accepts every card in `CardCatalog`. The first Premodern card would then be legal in all five rulesets. `Ruleset` needs a card pool: today's 883 names for Old School, and the 5,408 minus the banned ones for Premodern.
2. **Banned and restricted.** `Ruleset.COMMON` is restricted everywhere. Premodern restricts nothing and bans 33, so the list has to belong to each ruleset. "Banned" is new.
3. **The draft.** `Cube.ofAll` takes the whole catalog. It must take the Old School pool.
4. **Card names in saved games.** A named card is remembered as its place in the alphabetical list (`CardCatalog.names`). New cards move the places, so a saved game could change its named card in an update. Save the name, or let a game keep its own list.
5. **What the browser gets.** It loads all cards from `static/data/card-catalog-preview.json`: 421 KB for 883 cards, or 84 KB compressed with gzip. The first steps add little. With thousands of cards there should be one file for each pool.
6. **Texts.** `js/rulesets.js` compares every ruleset with the Swedish one, and lists the cards that are restricted there but not here. That makes no sense for Premodern, which needs a text of its own and the banned list. Where nothing is chosen, the Swedish rules are used, and that can stay.

How Old School stays safe:

- The Old School pool is a fixed list in a test. A card outside it must be refused by all five rulesets, in decks, sideboards, drafts and shared decks.
- The existing tests keep what they check. Those that go through every ruleset or the whole catalog (`DeckTest`, `CardCatalogTest`, `DraftTest`, `RobotsTest` and a few more) must ask for the Old School rulesets or the Old School pool instead.
- Premodern stays hidden behind a setting on the server until the owner opens it.
- New mechanics are added as new keys. An existing key does not change its meaning.

## What is built

**The separation.** `CardPool` says which cards belong to Old School and which to Premodern, and every `Ruleset` has a pool. `CardCatalog.load()` gives the Old School cards as before (985 since Fallen Empires, which has a pool of its own, `WITH_FALLEN_EMPIRES`); `load(true)`, which the setting turns on, adds the Premodern ones. A game remembers its pool, so that naming a card offers the cards of that format, and so that the places in the Old School list never move. The draft takes only the Old School pool. `CardPoolTest` holds all of this in place.

**Who can play it.** `CardAccess` gives each player a catalog. With names in `OS_SWE_PREMODERN_PLAYERS`, those accounts get all the cards, and everybody else gets the Old School catalog, so that the server is the same for them as when Premodern is closed: no ruleset, no decks, no cards, and "Unknown card" if they try. The server checks it when a deck is saved or sent, and when a game is opened, joined, searched for or agreed on. Somebody who is let in is told when the player they challenge is not. A game that has started goes on even if the list is changed. `PremodernPlayersTest` and `PremodernLobbyTest` hold this in place.

**The cards.** `cards/premodern-ability-keys.json` is written by hand. `scripts/premodern_cards.py` fills in the rules text and the card data from Scryfall's bulk file, and stops if a rules text has changed since the keys were written. `cards/premodern-cards.json` is the copy for the browser. It is not among the files that everybody can fetch: `/api/decks/premodern-cards` gives it to those who can play Premodern. `cards/premodern-names.json` is the list of the 499 cards that both formats have.

**The mechanics.** Alternative costs, buyback, flashback (`Casting`), cycling, echo, threshold, and damage divided as the player chooses. Step 2 added storm, scry for one card, triggered abilities as targets, phasing out an artifact until its controller untaps, costs that return lands or discard two different cards, and X as a number of cards in a cost. Each way to cast a card is sent to the client as a choice of its own, with its text.

**The three decks** in `decks/premodern-decks.json` are the lists of Sligh and Goblins in the [official gallery](https://premodernmagic.com/decks), read 2026-12-27, and the Stiflenought list named under [the order](#the-order).

**Tested.** `PremodernCardsTest` and `StiflenoughtCardsTest` have the rules of the new cards. Random players and the robots play whole games with all three decks. A person has not played it yet.

Choices that were made without asking, and that can be undone:

- Premodern is shown as a sixth ruleset, and not as a place of its own.
- A card in the hand is never cycled by a double click. It takes a click on "Cycling", because the card is gone afterwards.
- Fireblast is played by the robots only for the last points of damage, and they do not use Rishadan Port's second ability.
- Television shows only Old School decks, as before.
- The game stops for a player whose own Phyrexian Dreadnought is about to be sacrificed, if they hold something that can save it. Otherwise their own ability would resolve by itself, as it does in Old School.
- Too few creatures for Phyrexian Dreadnought is asked again. Choosing none gives it up.
- The player is not asked for X in Dominate. It is the mana value of the creature they point at.
- Storm first asks whether every copy keeps the target. Only then does it ask for each copy.
- What has phased out lies with the exiled cards, and is called "phased out" there and in the log.
- A robot casts Phyrexian Dreadnought only with Stifle or Vision Charm in hand and the mana for it. It never casts Vision Charm for anything else, nor Brain Freeze.
- "Leave them as they are" is a new button wherever cards are put in an order, also in Old School.

## The order

The 17 decks of the official gallery have 248 different cards between them, and the game has 27 of those. That is 221 cards to a complete gallery, not 5,000. So decks come first, and sets later.

| Step | Decks | New cards | New mechanics | Mechanic cards within reach |
|---|---|---|---|---|
| 0 | None. The changes in shared code | 0 | | |
| 1 | Sligh, Goblins | 28 | alternative cost, buyback, cycling, divided as you choose, echo, flashback, threshold | 363 |
| 2 | Stiflenought | 20 | storm, copy a spell or ability, scry, and phasing as Vision Charm needs it | 417 |
| 3 | UW Standstill, Deadguy Ale | 32 | kicker, two piles, choose a creature type | 521 |
| 4 | The Rock, Elves, Reanimator | 49 | fading, flash | 560 |
| 5 | Counter Rebels, 4-Colour Control, Zombie Spark, Lands | 42 | morph | 650 |
| 6 | Mono Brown, Tinker Prison, Recurring Survival, Trix, Frantic Storm, Dementia Drake | 62 | cumulative upkeep, from outside the game | 712 |
| 7 | The rest, by what players ask for: first the 538 familiar cards, then shadow, domain, flanking and madness, and the keyword phasing last | | | 864 |

"Within reach" counts the cards of the group "mechanic" that need no mechanic beyond those built so far. Their other sentences may still be new.

Why these two first: they are real decks against each other, both are mostly creatures and burn, and 23 of the 28 cards are in the main decks. Buyback and dividing damage are only in the sideboards, so the first game can be played without them. Step 3 adds a control deck and a black-white one, which makes five different decks to play and test with.

Why Stiflenought is second: the owner asked for it on 2026-12-27, as a staple of the format. It is also the smallest step that gives a new deck, and it brings the first blue deck, with counterspells against the two red ones. Eight of its 20 cards are in decks that come later, so only 12 are extra. It is not in the official gallery, so the 221 cards above do not include those 12.

- The list is Mono Blue Stiflenought by PieGonti, from [a guide of 2026-02-17](https://ultimateguard.com/en/blog/mastering-stiflenought-in-premodern-deck-guide-strategy-sideboard-plans), read 2026-12-27: 60 cards and 15 in the sideboard. Scryfall marks all of them as legal.
- The main deck needs 12 new cards, and the sideboard 8. The main deck comes first. Storm is only needed for Brain Freeze in the sideboard.
- Stifle builds on Rust, which already counters activated abilities. Triggered ones are new as targets.
- Vision Charm builds on Oubliette, which already phases a creature out. New: an artifact, and phasing in by itself before its controller untaps. The other 31 cards with phasing need the keyword as well.
- "Unless you sacrifice any number of creatures with total power 12 or greater" is new, and so is a cost of discarding an Island card and another card.

Every step ends the same way: rules tests for each new card and mechanic, whole games between the decks played by the robots, and then a person playing them.

Not decided, and not needed for step 1: rating, draft, robots with advice of their own, and pictures. The new cards can be drawn by the game like today's. Nothing here permits the use of card pictures.

## Other platforms

- The pool, the banned list and every legal choice stay on the server. A client gets the name of the ruleset and the choices it is offered.
- Kicker, flashback, cycling, morph and other ways to use a card are sent as choices with text, so that no client has to know the mechanics.
- A face-down card is sent to the opponent as a face-down card, without its name or id in any message, log or replay. This needs tests of its own.
- The rules stay in `engine`, `game` and `card`, without Spring.

## Repeating the count

```
python scripts/premodern_inventory.py --bulk data/scryfall/raw/default-cards.jsonl.gz --write
```

The bulk file is downloaded separately, following Scryfall's rules, and is never committed. The script reads no network. `PremodernInventoryTest` repeats the counts of this page from two small files in `src/test/resources/premodern`:

- `cards.json`: name, sets, group and mechanics of each card. It has no rules text. The data comes from Scryfall, which is not affiliated with this project.
- `decks.json`: the 17 decks of the official gallery, read 2026-12-27. The page has a broken letter in Hurkyl's Recall, which is corrected.

They are for tests only and are not part of the game.
