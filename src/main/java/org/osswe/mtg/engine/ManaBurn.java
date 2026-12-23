package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Some Old School rules keep mana burn: a player loses 1 life for each mana that is unspent when a step or phase ends. It is not damage. */
public final class ManaBurn {
    /** The game remembers it as something that is not forgotten at the end of the turn. */
    static final String KEY = "kept:mana_burn";

    private ManaBurn() {}

    public static boolean applies(GameState state) { return state.scheduled().facts().stream().anyMatch(fact -> fact.key().equals(KEY)); }

    /** What the players lose now, before their mana pools are emptied. */
    static GameState burn(GameState state, List<EngineEvent> events) {
        if (!applies(state) || state.players().values().stream().allMatch(player -> player.manaPool().total() == 0)) return state;
        Map<PlayerId, PlayerState> players = new HashMap<>();
        state.players().forEach((id, player) -> {
            int burned = player.manaPool().total();
            players.put(id, player.withLifeTotal(player.lifeTotal() - burned));
            if (burned > 0) events.add(new EngineEvent(EngineEvent.EventType.MANA_BURNED, id.value(), null, null, burned, state.step()));
        });
        return state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
    }
}
