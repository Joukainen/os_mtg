# Continuous effects and state-based actions

## Rules baseline

The engine targets the current Magic Comprehensive Rules, not the historical rules in force when an individual card was printed. The baseline reviewed for this implementation is the November 6, 2026 CR, especially 613 (continuous effects) and 704 (state-based actions). Update this baseline when Wizards publishes a new CR.

## Design

- `GameState` and `CardInstance` remain the authoritative, immutable game snapshot.
- `ContinuousEffectEngine` projects a fresh `DerivedGameState`; calculated values are never written back to card definitions or instances.
- Continuous effects are explicit data with a layer, sublayer, timestamp, incarnation-aware affected-object references, and dependency edges.
- Layer 1 copy effects are applied before layers 2–7. Copying reads the source's current copiable projection and preserves the target's controller.
- Layers 2–6 are applied in layer order. Layer 7 is ordered 7a–7d, with characteristic-defining P/T effects in 7a, set effects in 7b, modifications in 7c, counters in 7c, and P/T switches in 7d.
- `StateBasedActionEngine` evaluates all currently modeled actions against one snapshot. `apply` consumes the batch as one state transition.
- Destruction is deliberately distinct from a put-into-graveyard action. A destruction-replacement callback can return a replacement battlefield state (for example, a regenerated creature).
- `GameSettler` repeats projection and SBA evaluation until stable, then delegates placement of waiting triggered abilities. Trigger detection and APNAP ordering belong to the trigger subsystem, not the SBA engine.

## Currently implemented

### Continuous-effect projection

- Base copiable characteristics: name, mana cost, type line, colors, structured ability keys, rules text, power and toughness.
- Copy, control, text, type, color, ability, and power/toughness effect operations.
- Timestamp ordering and explicit dependency edges within the same layer/sublayer.
- P/T setting, modification, switching, +1/+1/-1/-1 counter arithmetic, and a layer 7a controlled-subtype-count CDA descriptor (sufficient for Nightmare-style Swamp counting).
- Fresh projection on every call, so an expired/removed effect is absent when the caller omits it.

### State-based actions

- A player at 0 or less life loses (CR 704.5a).
- A player who attempted to draw from an empty library since the previous check loses (CR 704.5b); this transient fact is passed through `StateBasedActionContext`.
- A player with ten or more poison counters loses (CR 704.5c). Poison is stored on PlayerState and exposed in PlayerSummary.
- A token in any zone other than the battlefield ceases to exist (CR 704.5d).
- A creature with toughness 0 or less is put into its owner's graveyard (CR 704.5f).
- A creature with lethal marked damage is destroyed (CR 704.5g), with a replacement-state hook.
- The legend rule requests a controller choice and puts the other same-name legendary permanents into their owners' graveyards (CR 704.5j).
- The world rule uses battlefield timestamps and keeps only the newest world permanent; if the newest are tied, none survive (CR 704.5k).
- An Aura with no current battlefield attachment is put into its owner's graveyard (CR 704.5m).
- +1/+1 and -1/-1 counters annihilate in equal quantities (CR 704.5q).

## Deliberate gaps — do not call this a complete CR implementation yet

The existing domain model does not yet represent enough information to implement every applicable SBA or every CR 613 interaction correctly:

1. The legend choice is represented by a callback, not yet by a client-facing choice protocol or APNAP choice UI.
2. World-rule ordering requires every permanent entering the battlefield to use the timestamp-aware `moveTo(..., timestamp)` API. Existing legacy constructors default to timestamp zero; game transitions must be migrated before relying on this rule in live games.
3. Aura legality checks current object incarnation and common Enchant type/color/control qualifiers. Player attachments, graveyard attachments such as Animate Dead during its resolution sequence, protection/hexproof and all target-legality constraints are not modeled.
4. Spell copies are represented as stack objects but the stack-resolution path that removes a copy without moving a physical card is not implemented yet.
5. Deathtouch damage needs damage-source metadata; the current model only stores a marked-damage total. Deathtouch is outside the Alpha–The Dark card pool.
6. Planeswalker loyalty SBAs are outside the Alpha–The Dark card pool and are not modeled.
7. The engine can apply explicit characteristic-defining descriptors, including a Nightmare-style land-subtype count, but it does not discover characteristic-defining abilities from card definitions automatically. Dynamic CR 613.8 dependency detection and timestamped counter ordering are not fully modeled.
8. Static abilities must be converted into active, incarnation-aware continuous-effect descriptors by a future effect collector. The current engine accepts descriptors; it does not yet discover them from card text or abilities.
9. Layer operations are a typed foundation, not a complete interpreter for arbitrary Oracle text. Card-specific effect generation and duration/expiration tracking remain application responsibilities.
10. A game-ending SBA marks the game completed but the current model does not record winner/draw outcome.
11. The battlefield timestamp must be assigned by game transitions; legacy construction paths default it to zero. The current world rule is only trustworthy after those transitions are migrated.
12. Continuous control changes are reflected in DerivedGameState, but PlayerState battlefield indexes still reflect the stored CardInstance controller. Game rules and views must use the derived controller; a later zone/index refactor should remove this split.
13. Copy effects currently reference a live source incarnation. Effects that must retain last-known copiable values after a source leaves need a captured copy-value snapshot.
14. CardDefinition now supports structured ability keys, but the card-data import must populate them consistently; oracleText is not parsed into abilities.

These are model gaps, not edge cases to paper over in the SBA evaluator. Add the missing domain data and rule tests before enabling the corresponding cards or interactions.

## Required integration contract

- Run settlement only at rules-defined priority boundaries, after a spell or ability has finished resolving; do not run SBAs during the middle of resolution.
- Pass failed-draw facts only for the current check window, then clear the context.
- Supply only continuous effects that are active in the current state; remove effects whose duration ended or whose source/conditions no longer apply.
- The trigger callback must return the exact same GameState instance when no waiting triggers were placed; after it changes the stack, settlement repeats.
- A destruction replacement must return a valid replacement CardInstance with the same physical/object identity in the battlefield. A no-op replacement will correctly hit the settlement iteration guard rather than silently granting priority.
- Do not grant priority until settlement returns stable.

## Regression tests

The tests cover layer ordering, P/T sublayers 7a–7d and a Nightmare-style CDA, copy characteristics, incarnation-aware effect targets, dependency ordering, structured base abilities, counter arithmetic, token ceasing, poison loss, immutable base data, simultaneous lethal-creature actions, zero toughness, destruction replacement, player loss, failed empty-library draw, legend choices, world timestamps, Aura attachment validity, and settlement convergence/loop protection.
