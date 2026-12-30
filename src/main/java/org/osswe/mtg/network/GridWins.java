package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.HashMap;
import java.util.UUID;

/** Remembers which drafts of open cards the players have won against a robot. */
interface GridWins {
    /** How many are needed to have beaten the robot. */
    int NEEDED = 3;

    /** Each draft counts once, however many times it is told. */
    void add(String player, UUID draft, Instant when);

    /** When the player won them, the oldest first. */
    List<Instant> of(String player);

    /** Forgets everything when the server stops. */
    static GridWins inMemory() {
        return new GridWins() {
            private final Map<String, Map<UUID, Instant>> kept = new HashMap<>();

            @Override public void add(String player, UUID draft, Instant when) { kept.computeIfAbsent(AccountService.key(player), any -> new TreeMap<>()).putIfAbsent(draft, when); }

            @Override public List<Instant> of(String player) { return kept.getOrDefault(AccountService.key(player), Map.of()).values().stream().sorted().toList(); }
        };
    }
}
