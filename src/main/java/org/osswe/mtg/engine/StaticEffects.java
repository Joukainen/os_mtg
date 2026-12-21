package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns static abilities of permanents into continuous effects.
 *
 * <p>Ability key: {@code enchanted_pt:<power>/<toughness>}, for example Holy Strength {@code enchanted_pt:+1/+2}.
 */
final class StaticEffects {
    private static final String ENCHANTED_PT = "enchanted_pt:";

    private StaticEffects() {}

    static List<ContinuousEffect> collect(GameState state) {
        List<ContinuousEffect> effects = new ArrayList<>();
        for (CardInstance card : state.cardInstances().values()) {
            if (card.zone() != Zone.BATTLEFIELD || card.attachedTo() == null) continue;
            for (String key : state.cardDefinitions().get(card.cardDefinitionId()).abilities()) {
                if (!key.startsWith(ENCHANTED_PT)) continue;
                String[] change = key.substring(ENCHANTED_PT.length()).split("/");
                effects.add(new ContinuousEffect(card.instanceId(), card.battlefieldTimestamp(),
                        ContinuousEffect.Layer.POWER_TOUGHNESS, 3, Set.of(card.attachedTo()), Set.of(),
                        ContinuousEffect.Operation.MODIFY_POWER_TOUGHNESS, Map.of(),
                        Integer.parseInt(change[0]), Integer.parseInt(change[1]), null));
            }
        }
        return effects;
    }
}
