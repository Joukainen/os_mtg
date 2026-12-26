package org.osswe.mtg.engine;

import org.osswe.mtg.game.GameState;
import org.osswe.mtg.game.PlayerId;
import org.osswe.mtg.game.Scheduled;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * Chance that also decides the order of a whole library, so that the players can check it afterwards. Every other kind of chance
 * comes from the methods of {@link RandomGenerator}.
 */
public interface LibraryShuffler extends RandomGenerator {
    /** How many times the library of a player has been shuffled in this game, also in the games inside it. */
    String COUNT = "kept:shuffles";

    /**
     * Must give the same order every time it is asked the same, and must not remember that it was asked: the engine can try something
     * that is then not done.
     *
     * @param number how many times this library has been shuffled before
     * @param names  every card to shuffle, with its name
     */
    List<UUID> shuffle(PlayerId owner, int number, Map<UUID, String> names);

    static int count(GameState state, PlayerId owner) {
        return state.scheduled().facts(COUNT).stream().filter(fact -> fact.player().equals(owner)).mapToInt(Scheduled.Fact::amount).sum();
    }

    /** The cards in a new order, as the next library of the player. {@link #counted} must follow. */
    static List<UUID> shuffled(GameState state, PlayerId owner, List<UUID> cards, RandomGenerator random) {
        if (random instanceof LibraryShuffler shuffler) {
            return new ArrayList<>(shuffler.shuffle(owner, count(state, owner), cards.stream().collect(Collectors.toMap(card -> card,
                    card -> state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId()).name()))));
        }
        List<UUID> library = new ArrayList<>(cards);
        Collections.shuffle(library, random);
        return library;
    }

    /** Remembers that the library of the player has been shuffled once more, if anybody needs to know. */
    static GameState counted(GameState state, PlayerId owner, RandomGenerator random) {
        return random instanceof LibraryShuffler ? withCount(state, owner, count(state, owner) + 1) : state;
    }

    static GameState withCount(GameState state, PlayerId owner, int count) {
        return state.withScheduled(state.scheduled().with(edit -> {
            edit.facts.removeIf(fact -> fact.key().equals(COUNT) && fact.player().equals(owner));
            if (count > 0) edit.facts.add(new Scheduled.Fact(COUNT, owner, null, null, count));
        }));
    }
}
