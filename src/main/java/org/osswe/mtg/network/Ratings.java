package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Keeps the ratings of the players. */
interface Ratings {
    /** {@link Rating#NEW} for a player without matches. */
    Rating of(String player, Rating.Kind kind);

    /** Saves what a match changed for both players, or for neither of them. */
    void save(Rating.Kind kind, String one, Rating ofOne, String two, Rating ofTwo);

    /** The keys of the {@link Rating#MOXEN} best players in ranked who are good enough for it, as {@link AccountService#key} makes them. */
    List<String> best();

    /** Forgets everything when the server stops. */
    static Ratings inMemory() {
        return new Ratings() {
            private final Map<Rating.Kind, Map<String, Rating>> kept = new HashMap<>();

            private Map<String, Rating> all(Rating.Kind kind) { return kept.computeIfAbsent(kind, any -> new HashMap<>()); }

            @Override public Rating of(String player, Rating.Kind kind) { return all(kind).getOrDefault(AccountService.key(player), Rating.NEW); }

            @Override
            public void save(Rating.Kind kind, String one, Rating ofOne, String two, Rating ofTwo) {
                all(kind).put(AccountService.key(one), ofOne);
                all(kind).put(AccountService.key(two), ofTwo);
            }

            @Override
            public List<String> best() {
                return all(Rating.Kind.RANKED).entrySet().stream().filter(entry -> !entry.getValue().isProvisional() && entry.getValue().rating() >= Rating.RUBY)
                        .sorted(Comparator.comparing((Map.Entry<String, Rating> entry) -> -entry.getValue().rating()).thenComparing(Map.Entry::getKey))
                        .limit(Rating.MOXEN).map(Map.Entry::getKey).toList();
            }
        };
    }
}
