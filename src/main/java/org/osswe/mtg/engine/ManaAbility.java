package org.osswe.mtg.engine;

import org.osswe.mtg.game.DerivedCharacteristics;

import java.util.ArrayList;
import java.util.List;

/**
 * A "{T}: Add ..." ability, optionally with "Sacrifice this" in its cost.
 *
 * <p>Ability keys: {@code mana_tap:<options>} and {@code mana_tap_sacrifice:<options>}, where options are
 * separated by {@code |} and use one letter per mana. Examples: Sol Ring {@code mana_tap:CC}, Birds of
 * Paradise {@code mana_tap:W|U|B|R|G}. Basic land types need no key (CR 305.6). Fellwar Stone has
 * {@code mana_tap_like_opponents_lands}, which depends on the other player's lands.
 *
 * @param mana the mana this option adds, one letter per mana
 */
public record ManaAbility(String mana, boolean sacrifice) {
    private static final String TAP = "mana_tap:";
    private static final String TAP_SACRIFICE = "mana_tap_sacrifice:";
    static final String LIKE_OPPONENTS_LANDS = "mana_tap_like_opponents_lands";

    static List<ManaAbility> of(DerivedCharacteristics permanent) {
        List<ManaAbility> result = new ArrayList<>();
        if (permanent.isLand()) {
            if (permanent.subtypes().contains("Plains")) result.add(new ManaAbility("W", false));
            if (permanent.subtypes().contains("Island")) result.add(new ManaAbility("U", false));
            if (permanent.subtypes().contains("Swamp")) result.add(new ManaAbility("B", false));
            if (permanent.subtypes().contains("Mountain")) result.add(new ManaAbility("R", false));
            if (permanent.subtypes().contains("Forest")) result.add(new ManaAbility("G", false));
        }
        for (String key : permanent.abilities()) {
            if (key.startsWith(TAP)) add(result, key.substring(TAP.length()), false);
            if (key.startsWith(TAP_SACRIFICE)) add(result, key.substring(TAP_SACRIFICE.length()), true);
        }
        return List.copyOf(result);
    }

    private static void add(List<ManaAbility> result, String options, boolean sacrifice) {
        for (String option : options.split("\\|")) result.add(new ManaAbility(option, sacrifice));
    }
}
