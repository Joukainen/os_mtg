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

    /**
     * The mana to spend on X. The player may choose it, but there is only something to choose when more is left in the pool. Then
     * it is what can pay for the most creature cards in their hand, and otherwise the suggested payment.
     */
    static ManaPool payment(GameState state, PlayerId player, ManaPool pool, ManaPool suggested) {
        List<ManaCost> costs = state.players().get(player).hand().stream().map(id -> Effects.definition(state, id)).filter(card -> SpellEngine.hasType(card, "Creature"))
                .map(CardDefinition::manaCost).toList();
        ManaPool best = suggested;
        long most = costs.stream().filter(cost -> suggested.suggestPayment(cost, 0).isPresent()).count();
        for (ManaPool other : payments(pool, suggested.total())) {
            long paid = costs.stream().filter(cost -> other.suggestPayment(cost, 0).isPresent()).count();
            if (paid <= most) continue;
            most = paid;
            best = other;
        }
        return best;
    }

    private static List<ManaPool> payments(ManaPool pool, int total) {
        List<ManaPool> ways = new ArrayList<>();
        for (int w = 0; w <= Math.min(pool.white(), total); w++) for (int u = 0; u <= Math.min(pool.blue(), total - w); u++)
            for (int b = 0; b <= Math.min(pool.black(), total - w - u); b++) for (int r = 0; r <= Math.min(pool.red(), total - w - u - b); r++)
                for (int g = 0; g <= Math.min(pool.green(), total - w - u - b - r); g++) {
                    int colorless = total - w - u - b - r - g;
                    if (colorless <= pool.colorless()) ways.add(new ManaPool(w, u, b, r, g, colorless));
                }
        return ways;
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
