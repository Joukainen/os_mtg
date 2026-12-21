# Handoff: effects until end of turn

- Author: Claude
- Branch: `feat/claude-until-end-of-turn`
- Base branch: `feat/claude-combat` (PR 9). This branch depends on it.
- Rules source: Comprehensive Rules of November 6, 2026
- Tests: `mvn verify` PASS locally (Java 21, Windows), 128 tests

## What works now

- Instants and sorceries can change creatures until end of turn: power and toughness, a gained keyword, or switched power and toughness.
- The change applies to one target, or to every permanent that matches a description.
- The affected permanents are fixed on resolution (611.2c). A creature that leaves and returns is a new object and is not affected (400.7).
- The effects end in the cleanup step at the same time as damage is removed (514.2). If a creature then dies, players get priority and another cleanup step follows (514.3a).

`GameState.untilEndOfTurn` holds the effects. `RulesSequencer` adds them to the effects of static abilities.

## Ability keys

`spell:until_end_of_turn:<change>:<target filter>` targets.
`spell:until_end_of_turn_all:<change>:<filter>` does not target.

The change is `+3/+3` (signs required, a number may be `X`), `switch`, or a keyword key such as `flying`.
Filters have three new words: `attacking`, `blocking` and `you_control`.

| Card | Key |
|---|---|
| Giant Growth | `spell:until_end_of_turn:+3/+3:creature` |
| Howl from Beyond | `spell:until_end_of_turn:+X/+0:creature` |
| Jump | `spell:until_end_of_turn:flying:creature` |
| Righteousness | `spell:until_end_of_turn:+7/+7:creature blocking` |
| Transmutation | `spell:until_end_of_turn:switch:creature` |
| Army of Allah | `spell:until_end_of_turn_all:+2/+0:creature attacking` |
| Morale | `spell:until_end_of_turn_all:+1/+1:creature attacking` |
| Piety | `spell:until_end_of_turn_all:+0/+3:creature blocking` |
| Shield Wall | `spell:until_end_of_turn_all:+0/+2:creature you_control` |
| Holy Light | `spell:until_end_of_turn_all:-1/-1:creature nonwhite` |
| Hell Swarm | `spell:until_end_of_turn_all:-1/-0:creature` |
| Marsh Gas | `spell:until_end_of_turn_all:-2/-0:creature` |

The card texts were read from Scryfall on December 21, 2026. Morale, Piety and Marsh Gas have no test of
their own; they use the same code as the others.

## Known limitations

- One change per spell. Cards that also do something else are not supported, for example Berserk, Blood Lust and Rapid Fire.
- No amounts based on mana value (Great Defender), color changes, control changes, or several targets.
- Activated abilities of permanents, such as "{R}: This creature gets +1/+0 until end of turn", are not supported yet.
- `PlayerView` does not show changed power, toughness or abilities.

## Requested review

1. Is any effect kept or ended at the wrong time, especially around cleanup?
2. `Targets`: are `attacking` and `blocking` right in every step of combat?
