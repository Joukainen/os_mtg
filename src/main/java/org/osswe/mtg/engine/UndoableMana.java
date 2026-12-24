package org.osswe.mtg.engine;

import org.osswe.mtg.game.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The mana a player has made in this step and can still take back, because it has not been used. It is a convenience and not a rule.
 *
 * <p>Until the player does anything else, everything can be taken back, also Black Lotus and City of Brass: the game is played again from
 * {@code start} without it. Later, a permanent can be untapped if nothing but mana came of tapping it, it has been tapped ever since, and as
 * much of that mana is left. It does not matter which of several equal lands a spell was paid with.
 *
 * @param earlier what was tapped before {@code start}, in order
 * @param unspent how much of the mana from {@code earlier} is left. Other mana, as from Dark Ritual, never makes it more
 * @param latest  what was tapped since {@code start}, with nothing else in between
 * @param now     the game after the last of it
 */
public record UndoableMana(PlayerId player, List<Made> earlier, ManaPool unspent, GameState start, List<AutoTap.Tap> latest, GameState now) {
    public static final UndoableMana NONE = new UndoableMana(null, List.of(), ManaPool.empty(), null, List.of(), null);

    /** @param restriction what remembers that this mana can only be spent on certain spells, or null */
    public record Made(AutoTap.Tap tap, ManaPool mana, Scheduled.Fact restriction) { }

    public record Undone(EngineResult result, UndoableMana left) { }

    /** The permanents that can be untapped, or brought back, in the order they were tapped. */
    public List<UUID> permanents(GameState state, PlayerId viewer) {
        if (now == null || now != state || !viewer.equals(player)) return List.of();
        List<UUID> all = new ArrayList<>(earlier.stream().filter(this::isLeft).map(made -> made.tap().cardId()).toList());
        latest.forEach(tap -> all.add(tap.cardId()));
        return List.copyOf(all);
    }

    private boolean isLeft(Made made) {
        return made.restriction() == null ? unspent.contains(made.mana()) : start.scheduled().facts().contains(made.restriction());
    }

    /** The player has tapped these for mana. */
    UndoableMana tapped(PlayerId actor, GameState before, List<AutoTap.Tap> taps, GameState after) {
        if (after.priority().playerWithPriority().filter(actor::equals).isEmpty()) return NONE;
        UndoableMana known = actor.equals(player) && now == before ? this : new UndoableMana(actor, List.of(), ManaPool.empty(), before, List.of(), before);
        List<AutoTap.Tap> all = new ArrayList<>(known.latest());
        all.addAll(taps);
        return new UndoableMana(actor, known.earlier(), known.unspent(), known.start(), List.copyOf(all), after);
    }

    /** Something else than making mana or taking it back has happened. */
    UndoableMana goOn(RulesSequencer sequencer, GameState next) {
        if (now == null || now == next) return this;
        if (next.status() != GameStatus.ACTIVE || next.turnNumber() != now.turnNumber() || next.step() != now.step()
                || RulesSequencer.subgames(next) != RulesSequencer.subgames(now)) return NONE;
        List<Made> made = new ArrayList<>(earlier);
        ManaPool left = unspent;
        GameState state = start;
        for (AutoTap.Tap tap : latest) {
            EngineResult result = sequencer.tapForMana(state, player, List.of(tap));
            if (RulesSequencer.onlyMadeMana(state, result)) {
                List<Scheduled.Fact> restrictions = new ArrayList<>(result.state().scheduled().facts());
                state.scheduled().facts().forEach(restrictions::remove);
                ManaPool mana = result.state().players().get(player).manaPool().minus(state.players().get(player).manaPool());
                made.add(new Made(tap, mana, restrictions.isEmpty() ? null : restrictions.getFirst()));
                if (restrictions.isEmpty()) left = left.plus(mana);
            }
            state = result.state();
        }
        made.removeIf(each -> !isStillTapped(next, each.tap().cardId()));
        return made.isEmpty() ? NONE : new UndoableMana(player, List.copyOf(made), left.atMost(SpellEngine.unrestricted(next, player)), next, List.of(), next);
    }

    private boolean isStillTapped(GameState state, UUID id) {
        CardInstance card = state.cardInstances().get(id);
        return card != null && card.tapped() && card.controllerId().equals(player) && state.players().get(player).battlefield().contains(id);
    }

    /** Takes back the mana of one permanent, or of all of them if {@code cardId} is null. */
    Undone undo(RulesSequencer sequencer, GameState state, PlayerId actor, UUID cardId) {
        List<UUID> possible = permanents(state, actor);
        if (cardId == null ? possible.isEmpty() : !possible.contains(cardId)) throw new GameRuleViolation("This mana cannot be taken back");
        List<AutoTap.Tap> kept = cardId == null ? List.of() : latest.stream().filter(tap -> !tap.cardId().equals(cardId)).toList();
        UndoableMana left = new UndoableMana(player, earlier, unspent, start, kept, now);
        // The last one first: what is left of the mana can be too little for all of them.
        if (kept.size() == latest.size() || cardId == null) {
            for (Made made : earlier.reversed()) if ((cardId == null || made.tap().cardId().equals(cardId)) && left.isLeft(made)) left = left.without(made);
        }
        EngineResult result = sequencer.undoMana(state, actor, left.start(), kept);
        return new Undone(result, new UndoableMana(player, left.earlier(), left.unspent(), left.start(), kept, result.state()));
    }

    private UndoableMana without(Made made) {
        PlayerState owner = start.players().get(player);
        CardInstance card = start.cardInstances().get(made.tap().cardId()).withTapped(false);
        GameState untapped = Zones.withPlayer(Zones.withCard(start, card), owner.withManaPool(owner.manaPool().minus(made.mana())));
        // It is as if it had never been tapped, so nothing may trigger because it has become untapped.
        Scheduled.Seen seen = start.scheduled().seen();
        if (seen != null && seen.permanents().containsKey(card.instanceId())) {
            Map<UUID, Scheduled.LastSeen> permanents = new HashMap<>(seen.permanents());
            permanents.computeIfPresent(card.instanceId(), (id, last) -> new Scheduled.LastSeen(card, last.characteristics()));
            untapped = untapped.withScheduled(untapped.scheduled().with(edit -> edit.seen = new Scheduled.Seen(permanents, seen.combat(), seen.gone())));
        }
        if (made.restriction() != null) untapped = untapped.withScheduled(untapped.scheduled().with(edit -> edit.facts.remove(made.restriction())));
        return new UndoableMana(player, earlier.stream().filter(each -> each != made).toList(),
                made.restriction() == null ? unspent.minus(made.mana()) : unspent, untapped, latest, now);
    }
}
