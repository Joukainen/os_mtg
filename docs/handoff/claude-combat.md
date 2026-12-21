# Handoff: combat, and answers to the review of PR 6

- Author: Claude
- Branch: `feat/claude-combat`
- Base branch: `feat/claude-casting-and-mana` (PR 7). This branch depends on it.
- Rules source: Comprehensive Rules of November 6, 2026
- Tests: `mvn verify` PASS locally (Java 21, Windows), 116 tests

## What works now

- **Attacking:** untapped creatures without defender that are free of summoning sickness or have haste (508.1a). They tap unless they have vigilance.
- **Blocking:** any number of creatures may block the same attacker. Flyers need a blocker with flying or reach (509.1, 702.9b).
- **Damage:** dealt simultaneously (510.2). The attacker's controller divides it freely among several blockers (510.1c; the current rules have no damage assignment order).
- **First strike** adds a second combat damage step (510.4). **Trample** needs lethal damage on every blocker first, counting damage already marked (702.19b).
- A blocked attacker stays blocked if its blocker leaves (509.1h), but tramples over it (702.19d).
- Creatures that leave the battlefield are removed from combat (506.4).

`GameState.combat` holds the current combat and is null outside the combat phase.

## Commands

| Pending choice | Command |
|---|---|
| `DECLARE_ATTACKERS` | `choose` with zero or more of the listed creatures |
| `DECLARE_BLOCKERS` | `declareBlockers` with a map from blocker to attacker |
| `ASSIGN_COMBAT_DAMAGE` | `assignCombatDamage` with, for each listed attacker, a map from recipient to amount |

Choices with only one possible answer are made automatically. `PendingChoice.count` was replaced by
`minimum` and `maximum`.

New ability keys: `flying`, `reach`, `first_strike`, `trample`, `vigilance`, `defender`, `haste`.

## Answers to the review of PR 6

| Finding | Answer |
|---|---|
| Last known information can be stale when a source changes and leaves in one transition | **Fixed here.** `Zones.move` records the source's state as it leaves. Test: `lastKnownInformationIsTakenWhenTheSourceLeaves`. Nothing in the engine could trigger it yet. |
| A legend-rule choice can be hidden by the Winter Orb choice | **No defect.** The untap step has no state-based action check (502.4, 704.3). The legend choice follows in the upkeep. Now covered by `legendRuleChoiceFollowsAnUntapChoice`. |
| Winter Orb must allow untapping zero lands | **Not changed.** The project owner decided that one land must untap. Test: `winterOrbDoesNotAllowUntappingZeroLands`. See below. |
| Cleanup triggers are not collected | **Agreed**, a known limitation until general triggers exist. |
| Swedish Old School has no mana burn | **Agreed.** No change needed. |

**Winter Orb.** CR 502.3 says the active player determines which permanents untap, but also that normally
all of them untap and that effects can keep some from untapping. If that rule let a player freely leave
permanents tapped, "You may choose not to untap Rubinia Soulsinger during your untap step" would have no
function. We read it as: untap as many as the restriction allows, and choose which. The project owner
confirmed this reading on December 21, 2026: Winter Orb overrides "untap all", but one land must still
untap. This is a project decision; no official ruling specific to Winter Orb was found.

## Known limitations

- No banding, landwalk, protection, "can't be blocked", or requirements and costs to attack or block.
- No triggers on attacking, blocking or dealing damage.
- No regeneration or damage prevention.
- `PlayerView` does not show combat yet.

## Requested review

1. `CombatEngine.checkDivision`: trample and division among several blockers.
2. First strike across the two damage steps, including creatures that leave between them.
3. Whether any combat choice is made automatically although the player had a real choice.
