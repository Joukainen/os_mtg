package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.card.ManaCost;
import org.osswe.mtg.game.*;

import java.util.*;

/** Builds small game states for sequencer tests. */
final class TestTable {
    final PlayerId one = PlayerId.create();
    final PlayerId two = PlayerId.create();
    private final Map<UUID, CardDefinition> definitions = new HashMap<>();
    private final Map<UUID, CardInstance> cards = new HashMap<>();
    private final Map<PlayerId, Map<Zone, List<UUID>>> zones = new HashMap<>();
    private final Map<PlayerId, ManaPool> mana = new HashMap<>();

    void library(PlayerId p, int count) {
        for (int i = 0; i < count; i++) add(p, Zone.LIBRARY, "Island", "Basic Land — Island", null, false, 0, null);
    }
    UUID hand(PlayerId p, String name, String type) { return add(p, Zone.HAND, name, type, null, false, 0, null); }
    UUID permanent(PlayerId p, String name, String type, String ability, boolean tapped) {
        return add(p, Zone.BATTLEFIELD, name, type, ability, tapped, 0, null);
    }
    UUID creature(PlayerId p, int damage, String toughness) {
        return add(p, Zone.BATTLEFIELD, "Bear", "Creature — Bear", null, false, damage, toughness);
    }
    /** Adds a card with real rules data. */
    UUID card(PlayerId p, Zone zone, String name, String cost, String type, String text, String colors,
              Integer power, Integer toughness, String... abilities) {
        UUID definition = UUID.randomUUID(), id = UUID.randomUUID();
        definitions.put(definition, new CardDefinition(definition, name, ManaCost.parse(cost), type, text,
                colors.isEmpty() ? Set.of() : Set.of(colors.split("")), power == null ? null : power.toString(),
                toughness == null ? null : toughness.toString(), Set.copyOf(List.of(abilities))));
        put(p, zone, definition, id, false, 0);
        return id;
    }
    /** Adds a card from the card files. */
    UUID card(PlayerId p, Zone zone, CardDefinition definition) {
        UUID id = UUID.randomUUID();
        definitions.put(definition.oracleId(), definition);
        put(p, zone, definition.oracleId(), id, false, 0);
        return id;
    }
    void mana(PlayerId p, ManaPool pool) { mana.put(p, pool); }

    private UUID add(PlayerId p, Zone zone, String name, String type, String ability, boolean tapped,
                     int damage, String toughness) {
        UUID definition = UUID.randomUUID(), id = UUID.randomUUID();
        definitions.put(definition, new CardDefinition(definition, name, ManaCost.zero(), type, "", Set.of(),
                toughness, toughness, ability == null ? Set.of() : Set.of(ability)));
        put(p, zone, definition, id, tapped, damage);
        return id;
    }

    private void put(PlayerId p, Zone zone, UUID definition, UUID id, boolean tapped, int damage) {
        cards.put(id, new CardInstance(id, definition, p, p, zone, tapped, damage, Map.of(), 0, null,
                zone == Zone.BATTLEFIELD ? cards.size() + 1 : 0, false));
        zones.computeIfAbsent(p, k -> new EnumMap<>(Zone.class)).computeIfAbsent(zone, k -> new ArrayList<>()).add(id);
    }

    /** Declares no attackers if that is the pending choice, so tests about other rules can pass through combat. */
    static GameState declineToAttack(RulesSequencer sequencer, GameState state) {
        return sequencer.pendingChoice(state).filter(c -> c.kind() == RulesSequencer.ChoiceKind.DECLARE_ATTACKERS)
                .map(c -> sequencer.choose(state, c.playerId(), List.of()).state()).orElse(state);
    }

    GameState state(int turn, GameStep step) {
        Map<PlayerId, PlayerState> players = new HashMap<>();
        for (PlayerId p : List.of(one, two)) {
            Map<Zone, List<UUID>> z = zones.getOrDefault(p, Map.of());
            players.put(p, new PlayerState(p, p.equals(one) ? "A" : "B", 20, mana.get(p),
                    z.get(Zone.LIBRARY), z.get(Zone.HAND), z.get(Zone.BATTLEFIELD), z.get(Zone.GRAVEYARD), List.of(), 0));
        }
        return new GameState(UUID.randomUUID(), 1000, turn, one, step, GameStatus.ACTIVE, players,
                definitions, cards, List.of(), PriorityState.closed());
    }
}
