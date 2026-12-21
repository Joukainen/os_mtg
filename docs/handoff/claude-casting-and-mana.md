# Handoff: casting and mana

- Author: Claude
- Branch: `feat/claude-casting-and-mana`
- Base branch: `fix/rules-audit-and-sequencer` (PR 6). This branch depends on it.
- Rules source: Comprehensive Rules of November 6, 2026; Oracle text from Scryfall
- Tests: `mvn verify` PASS locally (Java 21, Windows), 101 tests

## What works now

- **Mana:** tap lands and other permanents for mana, including sacrifice (Black Lotus). Mana abilities skip the stack (605.3b), and pools empty after each step (500.5).
- **Casting:** timing, target, X and an exact payment are checked before anything changes. The caster keeps priority (601.2, 117.3c).
- **Resolution:** targets are rechecked (608.2b). Permanents enter the battlefield, Auras enter attached (608.3c), and other spells go to the graveyard after their effect (608.2n).
- **Summoning sickness** for creatures' mana abilities (302.6), using the revision at which each player's latest turn began.
- **Static power/toughness changes** from Auras such as Weakness and Holy Strength.

Entry points are `RulesSequencer.castSpell`, `activateManaAbility` and `manaAbilities`.
`ManaPool.suggestPayment` proposes a payment, but the player's client must send the one it wants.

## Ability keys

`CardDefinition.abilities` decides what a card does. Card names are never inspected.

| Key | Example |
|---|---|
| `mana_tap:<options>` | Sol Ring `mana_tap:CC`, Birds of Paradise `mana_tap:W\|U\|B\|R\|G` |
| `mana_tap_sacrifice:<options>` | Black Lotus `mana_tap_sacrifice:WWW\|UUU\|BBB\|RRR\|GGG` |
| `spell:<operation>:<amount>:<target filter>` | Lightning Bolt `spell:damage:3:any`, Ancestral Recall `spell:draw:3:player` |
| `enchanted_pt:<power>/<toughness>` | Holy Strength `enchanted_pt:+1/+2` |

Spell operations: `damage`, `destroy`, `counter`, `return_to_hand`, `draw`, `gain_life`, `add_mana`,
`exile_controller_gains_power`. The target filter syntax is documented in `Targets`.

Basic land types produce mana without a key (305.6). A card with rules text but no ability keys cannot be
cast. **Card importer: only add keys to a card when they cover all of its rules text.** One key is enough
for the engine to treat a permanent as supported, so a partial set would hide missing rules.

## Known limitations

- No combat, so games can only be won by spells or by an empty library.
- One target and one effect per spell. No modes, divided damage, additional costs or cost changes (Fireball, Healing Salve).
- No "until end of turn" effects (Giant Growth), regeneration, or activated abilities other than mana abilities and Relic Barrier.
- No triggers except Howling Mine. City of Brass must therefore stay without a key.
- No Auras on players or on cards in a graveyard (Animate Dead).
- Mana can only be produced before casting, not during it (605.3a). Mana left in the pool stays there until the step ends.
- Control-changing effects do not restart summoning sickness.
- Resolving a spell copy is not supported.
- `PlayerView` shows a spell on the stack by card id only, so an opponent's client cannot see its name yet. The WebSocket layer still rejects gameplay commands.

## Requested review

1. `SpellEngine.cast` and `resolve`: order of checks, and whether an illegal cast can ever change the state.
2. `Targets`: legality on casting compared with on resolution.
3. `GameState.presentSinceControllersTurnBegan`: summoning sickness across turns.
4. `StateBasedActionEngine.enchantAllows` was extracted from the existing Aura check. Its behavior should be unchanged.
