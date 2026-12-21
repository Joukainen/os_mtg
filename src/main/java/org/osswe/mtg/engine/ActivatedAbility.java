package org.osswe.mtg.engine;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * An activated ability with {@code {T}} in its cost, which uses the stack.
 *
 * <p>Ability key: {@code activated:<cost>:<condition>:<operation>:<amount>:<target filter>}. The cost is {@code tap} or
 * {@code tap_sacrifice}. The condition is empty or {@code seven_cards_in_hand}. The rest is as in {@link SpellAbility}.
 * Examples: Strip Mine {@code activated:tap_sacrifice::destroy::land}, Library of Alexandria
 * {@code activated:tap:seven_cards_in_hand:draw:1:}.
 */
record ActivatedAbility(String key, boolean sacrifice, boolean needsSevenCards, SpellAbility effect) {
    private static final String PREFIX = "activated:";

    static boolean isKey(String key) { return key.startsWith(PREFIX); }

    static Optional<ActivatedAbility> of(Set<String> abilities) {
        List<String> keys = abilities.stream().filter(ActivatedAbility::isKey).toList();
        if (keys.size() > 1) throw new IllegalStateException("Only one activated ability is supported: " + keys);
        return keys.stream().findFirst().map(ActivatedAbility::parse);
    }

    static ActivatedAbility parse(String key) {
        String[] parts = key.substring(PREFIX.length()).split(":", 3);
        if (parts.length != 3 || !Set.of("tap", "tap_sacrifice").contains(parts[0])
                || !Set.of("", "seven_cards_in_hand").contains(parts[1])) {
            throw new IllegalStateException("Malformed activated ability key: " + key);
        }
        return new ActivatedAbility(key, parts[0].equals("tap_sacrifice"), !parts[1].isEmpty(), SpellAbility.parse(parts[2]));
    }
}
