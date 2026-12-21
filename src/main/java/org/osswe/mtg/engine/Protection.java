package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.Set;
import java.util.UUID;

/**
 * Protection from colors, and permanents that some sources cannot damage.
 *
 * <p>Ability keys: {@code protection_<color letter>}, and {@code no_damage_from=<filter>} with a filter for the source
 * as in {@link Targets}.
 */
final class Protection {
    static final String PROTECTION = "protection_";
    static final String NO_DAMAGE_FROM = "no_damage_from=";

    private Protection() {}

    /** Whether something with these colors may not target, block or damage the object (CR 702.16). */
    static boolean isProtected(DerivedCharacteristics object, Set<String> colors) {
        return colors.stream().anyMatch(color -> object.abilities().contains(PROTECTION + color));
    }

    /** Whether all damage from this source to this permanent is prevented. */
    static boolean preventsDamage(GameState state, DerivedGameState derived, UUID source, UUID permanent) {
        DerivedCharacteristics from = derived.characteristics(source), to = derived.characteristics(permanent);
        return isProtected(to, from.colors()) || to.abilities().stream().filter(key -> key.startsWith(NO_DAMAGE_FROM))
                .anyMatch(key -> Targets.matches(key.substring(NO_DAMAGE_FROM.length()), to.controllerId(), permanent, state, source, from));
    }
}
