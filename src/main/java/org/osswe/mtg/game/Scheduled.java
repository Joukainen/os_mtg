package org.osswe.mtg.game;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * What spells have set up for later.
 *
 * @param extraTurns  the players who take an extra turn after this one; the most recently created turn is taken
 *                    first (CR 500.7)
 * @param delayedMana mana to add at the beginning of a player's next main phase
 * @param searching   the player who is searching their library while the top spell resolves; otherwise null
 */
public record Scheduled(List<PlayerId> extraTurns, List<DelayedMana> delayedMana, PlayerId searching) {
    private static final Scheduled NOTHING = new Scheduled(List.of(), List.of(), null);

    /** @param sourceId the card that created the delayed ability */
    public record DelayedMana(PlayerId controllerId, UUID sourceId, int amount) {}

    public Scheduled {
        extraTurns = List.copyOf(extraTurns);
        delayedMana = List.copyOf(delayedMana);
    }

    public static Scheduled nothing() { return NOTHING; }

    public Scheduled addExtraTurn(PlayerId player) {
        List<PlayerId> turns = new ArrayList<>(extraTurns);
        turns.addFirst(player);
        return new Scheduled(turns, delayedMana, searching);
    }

    public Scheduled withoutNextExtraTurn() {
        return new Scheduled(extraTurns.subList(1, extraTurns.size()), delayedMana, searching);
    }

    public Scheduled addMana(DelayedMana mana) {
        List<DelayedMana> all = new ArrayList<>(delayedMana);
        all.add(mana);
        return new Scheduled(extraTurns, all, searching);
    }

    public Scheduled withoutManaFor(PlayerId player) {
        return new Scheduled(extraTurns, delayedMana.stream().filter(mana -> !mana.controllerId().equals(player)).toList(), searching);
    }

    public Scheduled withSearching(PlayerId player) { return new Scheduled(extraTurns, delayedMana, player); }
}
