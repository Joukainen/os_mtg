package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.game.*;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Creatures cast face down with Illusionary Mask (CR 708).
 *
 * <p>The card is a 2/2 creature without a name, text, colors or cost for everybody, and those are the values that are copied.
 * What it really is stays in {@link CardInstance#ownDefinitionId}, so it is itself again in every other zone.
 */
final class FaceDown {
    /** Its name is only for the players; no card is called this. */
    static final CardDefinition CREATURE = new CardDefinition(UUID.nameUUIDFromBytes("face-down creature".getBytes(StandardCharsets.UTF_8)),
            "Face-down creature", ManaCost.zero(), "Creature", "", Set.of(), "2", "2", Set.of());

    private FaceDown() {}

    /** The creature cards in hand that the mana spent on X could have paid for. */
    static List<UUID> castable(GameState state, StackObject mask) {
        ManaPool paid = new ManaPool(paid(mask, "W"), paid(mask, "U"), paid(mask, "B"), paid(mask, "R"), paid(mask, "G"), paid(mask, "C"));
        return state.players().get(mask.controllerId()).hand().stream().filter(id -> {
            CardDefinition card = Effects.definition(state, id);
            return SpellEngine.hasType(card, "Creature") && state.cardInstances().get(id).counters("note:locked") == 0 && paid.suggestPayment(card.manaCost(), 0).isPresent();
        }).toList();
    }

    /** The ability on the stack knows which mana was spent. */
    static StackObject.Memory spent(StackObject.Memory memory, ManaPool payment) {
        return memory.with("paid_W", payment.white()).with("paid_U", payment.blue()).with("paid_B", payment.black())
                .with("paid_R", payment.red()).with("paid_G", payment.green()).with("paid_C", payment.colorless());
    }

    private static int paid(StackObject mask, String color) { return mask.memory().numbers().getOrDefault("paid_" + color, 0); }

    /** Casts the card face down while the ability on top of the stack resolves (CR 708.4). */
    static GameState cast(GameState state, UUID card, PlayerId caster, List<EngineEvent> events) {
        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.add(stack.size() - 1, StackObject.spell(caster, card, List.of(), 0));
        GameState next = Zones.move(state, card, Zone.STACK, caster, stack).withCopy(card, CREATURE);
        events.add(EngineEvent.of(EngineEvent.EventType.SPELL_CAST, caster.value(), card));
        return Zones.withCard(next, next.cardInstances().get(card).withCounters(CardInstance.FACE_DOWN, 1));
    }

    static GameState turnUp(GameState state, UUID id) {
        CardInstance card = state.cardInstances().get(id);
        return card == null || card.zone() != Zone.BATTLEFIELD || !card.isFaceDown() ? state : Zones.withCard(state, card.turnedUp());
    }

    /** Whether the permanent was turned up after its characteristics were worked out. */
    static boolean isOutdated(GameState state, DerivedGameState derived, UUID id) {
        CardInstance card = state.cardInstances().get(id);
        DerivedCharacteristics then = card == null || card.zone() != Zone.BATTLEFIELD ? null : derived.characteristics(id);
        return then != null && then.name().equals(CREATURE.name()) && !Effects.definition(state, id).name().equals(CREATURE.name());
    }
}
