package org.osswe.mtg.network;

import org.osswe.mtg.engine.AutoTap;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The payload of {@code DECIDE}. Only the fields that belong to the action are used.
 *
 * @param cardId   the card or permanent to use. For {@code UNDO_MANA}, the only one to untap, or null for all of them
 * @param targetId the target of {@code CAST} or {@code USE_ABILITY}
 * @param x        the value of X for {@code CAST} and {@code USE_ABILITY}; not needed when the targets decide it. For {@code REPEAT_FOR_MANA},
 *                 how much mana to make. For {@code PASS} while the opponent repeats something, the round to be asked again in, or null to allow all
 * @param mana     for {@code ADD_MANA} the mana to add; for {@code CAST} an optional exact payment
 * @param cards    the chosen objects for {@code CHOOSE} and {@code PUT_ON_BOTTOM}
 * @param blocks   for {@code BLOCK}, the attacker by blocker
 * @param damage   for {@code ASSIGN_DAMAGE}, the damage by recipient, by attacker
 * @param ability  for {@code USE_ABILITY}, the ability to use; not needed if the permanent has only one. For {@code CAST}, the
 *                 effect of a "choose one" spell
 * @param moreTargets the targets after the first
 * @param bands    for {@code CHOOSE} of attackers, groups of them that attack as bands
 * @param taps     for {@code CAST} and {@code USE_ABILITY}, what to tap for mana first; null to let the server find it
 * @param keep     with {@code taps}, the mana in the pool that is not spent on this, one letter for each, such as {@code RR}; null to let the server choose
 * @param always   for {@code CHOOSE} of the order of triggers: use this order without asking whenever the same abilities trigger together in this game
 * @param moreBlocks for {@code BLOCK}, all attackers by blocker for creatures that block several
 */
public record PlayerDecision(Action action, UUID cardId, UUID targetId, Integer x, String mana, List<UUID> cards,
                             Map<UUID, UUID> blocks, Map<UUID, Map<UUID, Integer>> damage, String ability,
                             List<UUID> moreTargets, List<List<UUID>> bands, Map<UUID, List<UUID>> moreBlocks, List<AutoTap.Tap> taps, String keep, Boolean always) {
    public enum Action {
        PLAY_FIRST, DRAW_FIRST, KEEP, MULLIGAN, PUT_ON_BOTTOM,
        PASS, PASS_TURN, PASS_TURN_NO_RESPONSES, PLAY_LAND, CAST, ADD_MANA, USE_ABILITY,
        ADD_ALL_MANA, UNDO_MANA, REPEAT_FOR_MANA,
        CHOOSE, BLOCK, ASSIGN_DAMAGE
    }

    /** Longer than the key of any ability. The longest names every choice of colors. */
    static final int LONGEST_ABILITY = 4_000;

    public PlayerDecision {
        if (action == null) throw new IllegalArgumentException("An action is required");
        // Everything is written in the record of the game, so nobody may fill it with nonsense.
        if (mana != null && mana.length() > 1_000 || ability != null && ability.length() > LONGEST_ABILITY) throw new IllegalArgumentException("The decision is too long");
        cards = cards == null ? List.of() : cards;
        moreTargets = moreTargets == null ? List.of() : moreTargets;
        blocks = blocks == null ? Map.of() : blocks;
        bands = bands == null ? List.of() : bands;
        moreBlocks = moreBlocks == null ? Map.of() : moreBlocks;
        if (bands.stream().anyMatch(band -> band == null || band.stream().anyMatch(id -> id == null)) || hasNull(moreBlocks)
                || moreBlocks.values().stream().anyMatch(attackers -> attackers.stream().anyMatch(id -> id == null))) {
            throw new IllegalArgumentException("Lists and maps cannot contain null");
        }
        damage = damage == null ? Map.of() : damage;
        if (taps != null && taps.stream().anyMatch(tap -> tap == null)) throw new IllegalArgumentException("Lists and maps cannot contain null");
        if (keep != null && (taps == null || keep.length() > 1_000 || !keep.matches("[WUBRGC]*"))) throw new IllegalArgumentException("keep is mana, and needs taps");
        if (cards.stream().anyMatch(id -> id == null) || moreTargets.stream().anyMatch(id -> id == null) || hasNull(blocks) || hasNull(damage)
                || damage.values().stream().anyMatch(PlayerDecision::hasNull)) {
            throw new IllegalArgumentException("Lists and maps cannot contain null");
        }
        boolean needsCard = switch (action) {
            case PLAY_LAND, CAST, ADD_MANA, USE_ABILITY, REPEAT_FOR_MANA -> true;
            default -> false;
        };
        if (needsCard && cardId == null) throw new IllegalArgumentException("cardId is required for " + action);
        if (action == Action.ADD_MANA && mana == null) throw new IllegalArgumentException("mana is required for " + action);
    }

    /** The same decision, with what the server is told to tap for it. */
    PlayerDecision paidWith(List<AutoTap.Tap> chosen) {
        return new PlayerDecision(action, cardId, targetId, x, mana, cards, blocks, damage, ability, moreTargets, bands, moreBlocks, chosen, null, always);
    }

    PlayerDecision withBlocks(Map<UUID, UUID> chosen) {
        return new PlayerDecision(action, cardId, targetId, x, mana, cards, chosen, damage, ability, moreTargets, bands, moreBlocks, taps, keep, always);
    }

    private static boolean hasNull(Map<?, ?> map) {
        return map.entrySet().stream().anyMatch(entry -> entry.getKey() == null || entry.getValue() == null);
    }
}
