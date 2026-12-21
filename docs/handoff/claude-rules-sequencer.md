# Handoff: rules fixes and turn sequencer

- Author: Claude
- Branch: `fix/rules-audit-and-sequencer`
- Base branch: `feat/priority-input-sequencer` at `45238d3d8c071c7c73fd0dc035070fe98f00c79b`
- Rules source: Comprehensive Rules of November 6, 2026; Oracle text and rulings from Scryfall
- Tests: `mvn verify` PASS locally (Java 21, Windows), 83 tests. CI: not run until the branch is pushed.

## Fixed

| Severity | Problem | Rule | Test |
|---|---|---|---|
| HIGH | The world rule kept the oldest world permanent. It must keep the newest. The old test asserted the wrong result. | 704.5k | `worldRuleKeepsUniqueNewestWorld` |
| HIGH | Relic Barrier tapped its target immediately, without priority or the stack. | 602.2, 117.3c, 608.2b | `relicBarrierRequiresPriority`, `tappingHowlingMineInResponseStopsTheExtraDraw`, `relicBarrierDoesNothingWhenItsTargetLeft` |
| MEDIUM | Animate Wall ("Enchant Wall") was put into the graveyard even on a legal Wall. | 303.4c, 704.5m | `enchantWallAuraIsLegalOnAWallOnly` |
| MEDIUM | "You control" Aura checks used the Aura's stored controller instead of its derived one. | 613, 704.5m | No dedicated test |
| MEDIUM | Priority could be opened during the untap step or in a finished game. | 117.3a | No dedicated test for the untap guard |

## Added: `RulesSequencer`

It runs turns from one decision to the next: untap with the Winter Orb choice, turn draw, Howling Mine
triggers, priority and stack resolution, state-based actions, the legend-rule choice, cleanup discard,
damage removal and the next turn. After every command either a player has priority, `pendingChoice`
describes a required choice, or the game is over. Pending choices are derived from `GameState`.

- Howling Mine checks its condition on trigger and on resolution, and uses last known information if it has left (603.4, 113.7a).
- The first player skips the first draw step (103.8a).
- The declare blockers and combat damage steps are skipped without attackers (508.8).
- Cleanup repeats if state-based actions gave players priority (514.3a).

`StackObject` has a new optional `source` snapshot. The previous constructors still work.

## Known limitations

- No spell casting or resolution, mana abilities, or attack declaration. **Two-player games are not playable yet.**
- An unsupported object on the stack makes the resolving pass fail; nothing in the sequencer can create one.
- Artifact rules read printed characteristics, not characteristics changed by continuous effects.
- Summoning sickness is not tracked, so an animated Relic Barrier is not restricted (602.5a).
- If both players have a legend-rule choice, the choices are applied one after the other, not simultaneously.
- The losing players are reported as `PLAYER_LOST` events; `GameState` does not store the result.
- The WebSocket layer still rejects gameplay commands.

## Requested review

1. Winter Orb: with an untapped Orb and tapped lands, the sequencer always untaps one land. May the player
   choose none? CR 502.3 and the Oracle text did not settle this for me. **Uncertain.**
2. Does the Swedish format we target use mana burn? The engine currently empties mana with no damage.
3. Please check the settlement and last-known-information handling in `RulesSequencer` in particular.
