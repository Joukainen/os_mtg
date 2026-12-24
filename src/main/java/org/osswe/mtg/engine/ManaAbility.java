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
 * {@code mana_tap_like_opponents_lands}, which depends on the other player's lands. {@code mana_tap_hurts:<options>:<damage>}
 * also deals damage to the player, and {@code mana_tap_only:<options>:<filter>} is mana for spells that match. A few more,
 * which depend on the table, are read by {@link SpellEngine}: {@code mana_instead:<condition>:<mana>} and
 * {@code mana_tap_counters:<mana>:<kind of counter>}.
 *
 * @param mana        the mana this option adds, one letter per mana
 * @param restriction what the mana can be spent on, as a filter; empty for anything
 */
public record ManaAbility(String mana, boolean sacrifice, int damage, String restriction) {
    private static final String TAP = "mana_tap:";
    private static final String TAP_SACRIFICE = "mana_tap_sacrifice:";
    private static final String TAP_HURTS = "mana_tap_hurts:";
    private static final String TAP_ONLY = "mana_tap_only:";
    static final String LIKE_OPPONENTS_LANDS = "mana_tap_like_opponents_lands";

    public ManaAbility(String mana, boolean sacrifice) { this(mana, sacrifice, 0, ""); }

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
            if (key.startsWith(TAP)) add(result, key.substring(TAP.length()), false, 0, "");
            if (key.startsWith(TAP_SACRIFICE)) add(result, key.substring(TAP_SACRIFICE.length()), true, 0, "");
            if (key.startsWith(TAP_HURTS)) add(result, key.split(":")[1], false, Integer.parseInt(key.split(":")[2]), "");
            if (key.startsWith(TAP_ONLY)) add(result, key.split(":")[1], false, 0, key.split(":")[2]);
        }
        return List.copyOf(result);
    }

    private static void add(List<ManaAbility> result, String options, boolean sacrifice, int damage, String restriction) {
        for (String option : options.split("\\|")) result.add(new ManaAbility(option, sacrifice, damage, restriction));
    }
}
