package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.game.*;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ManaLoopTest extends CardRulesTest {
    /** The first main phase, after the first player has cast Power Artifact on each of these. */
    private GameState enchanted(UUID... artifacts) {
        List<UUID> powers = Arrays.stream(artifacts).map(artifact -> hand(t.one, "Power Artifact")).toList();
        GameState state = main();
        for (int each = 0; each < artifacts.length; each++) state = resolve(cast(state, t.one, powers.get(each), artifacts[each]));
        return pools(state, ManaPool.empty(), null);
    }

    @Test
    void basaltMonolithWithPowerArtifactMakesTwoManaEachRound() {
        UUID monolith = mine("Basalt Monolith");
        GameState state = enchanted(monolith);
        ManaLoop loop = sequencer.manaLoop(state, t.one, monolith).orElseThrow();
        assertEquals(ManaPool.of("CC"), loop.gain());
        GameState asked = sequencer.beginRound(loop, state, t.one).state();
        assertEquals(t.two, asked.priority().playerWithPriority().orElseThrow());
        assertEquals(1, asked.stack().size());
        GameState once = sequencer.pass(asked, t.two).state();
        GameState all = sequencer.repeat(loop, state, once, t.one, 499);
        assertEquals(1000, all.players().get(t.one).manaPool().total());
        assertFalse(all.cardInstances().get(monolith).tapped());
        assertTrue(all.revision() > once.revision());
    }

    /** Four lands are enough on the turn after the monolith: two blue for Power Artifact, and a red for Fireball. */
    @Test
    void theThousandManaCanGoIntoOneFireball() {
        UUID monolith = mine("Basalt Monolith"), sea = mine("Volcanic Island"), island = mine("Island"), mountain = mine("Mountain");
        UUID power = hand(t.one, "Power Artifact"), fireball = hand(t.one, "Fireball");
        GameState state = pools(main(), ManaPool.empty(), null);
        for (UUID land : List.of(sea, island)) state = sequencer.activateManaAbility(state, t.one, land, new ManaAbility("U", false)).state();
        state = resolve(castIn(state, t.one, power, monolith, 0));
        ManaLoop loop = sequencer.manaLoop(state, t.one, monolith).orElseThrow();
        state = sequencer.repeat(loop, state, sequencer.pass(sequencer.beginRound(loop, state, t.one).state(), t.two).state(), t.one, 499);
        state = sequencer.activateManaAbility(state, t.one, mountain, new ManaAbility("R", false)).state();
        state = resolve(castIn(state, t.one, fireball, t.two.value(), 1000));
        assertEquals(-980, state.players().get(t.two).lifeTotal());
        assertEquals(20, state.players().get(t.one).lifeTotal());
        assertEquals(GameStatus.COMPLETED, state.status());
    }

    @Test
    void theThousandManaCanBecomeAThousandLifeWithAlabasterPotion() {
        UUID monolith = mine("Basalt Monolith"), potion = hand(t.one, "Alabaster Potion");
        List<UUID> plains = List.of(mine("Plains"), mine("Plains"));
        GameState state = enchanted(monolith);
        ManaLoop loop = sequencer.manaLoop(state, t.one, monolith).orElseThrow();
        state = sequencer.repeat(loop, state, sequencer.pass(sequencer.beginRound(loop, state, t.one).state(), t.two).state(), t.one, 499);
        for (UUID land : plains) state = sequencer.activateManaAbility(state, t.one, land, new ManaAbility("W", false)).state();
        String life = state.cardDefinitions().get(state.cardInstances().get(potion).cardDefinitionId()).abilities().stream().filter(key -> key.contains("life")).findFirst().orElseThrow();
        state = resolve(sequencer.castSpell(state, t.one, potion, life, List.of(t.one.value()), 1000, List.of()).state());
        assertEquals(1020, state.players().get(t.one).lifeTotal());
        assertEquals(0, state.players().get(t.one).manaPool().total());
    }

    @Test
    void playingEveryRoundGivesTheSame() {
        UUID monolith = mine("Basalt Monolith");
        GameState start = enchanted(monolith), state = start;
        ManaLoop loop = sequencer.manaLoop(state, t.one, monolith).orElseThrow();
        for (int round = 0; round < 20; round++) state = sequencer.pass(sequencer.beginRound(loop, state, t.one).state(), t.two).state();
        assertEquals(40, state.players().get(t.one).manaPool().total());
        assertTrue(loop.isSame(start, state, t.one));
    }

    @Test
    void otherwiseThereIsNoLoop() {
        UUID alone = mine("Basalt Monolith"), vault = mine("Mana Vault"), ring = mine("Sol Ring"), mountain = mine("Mountain");
        GameState state = enchanted(vault, ring);
        for (UUID card : List.of(alone, vault, ring, mountain)) assertTrue(sequencer.manaLoop(state, t.one, card).isEmpty());
    }

    @Test
    void onlyTheOneWithPriorityInTheirOwnTurnCanRepeat() {
        UUID monolith = mine("Basalt Monolith");
        GameState state = enchanted(monolith);
        assertTrue(sequencer.manaLoop(state, t.two, monolith).isEmpty());
        assertTrue(sequencer.manaLoop(sequencer.pass(state, t.one).state(), t.one, monolith).isEmpty());
    }

    @Test
    void shatterInResponseEndsIt() {
        UUID monolith = mine("Basalt Monolith"), shatter = hand(t.two, "Shatter");
        GameState state = enchanted(monolith);
        ManaLoop loop = sequencer.manaLoop(state, t.one, monolith).orElseThrow();
        GameState asked = sequencer.beginRound(loop, state, t.one).state();
        GameState answered = castOnly(asked, t.two, shatter, monolith);
        answered = sequencer.pass(sequencer.pass(answered, t.two).state(), t.one).state();
        assertFalse(answered.players().get(t.one).battlefield().contains(monolith));
        assertEquals(2, answered.players().get(t.one).manaPool().total());
        assertTrue(sequencer.manaLoop(answered, t.one, monolith).isEmpty());
    }

    /** The Monolith still untaps, since that was paid for, and the mana made so far is kept. But the next round costs as much as it gives. */
    @Test
    void disenchantOnPowerArtifactInResponseEndsItToo() {
        UUID monolith = mine("Basalt Monolith"), power = hand(t.one, "Power Artifact"), disenchant = hand(t.two, "Disenchant");
        GameState state = pools(resolve(cast(main(), t.one, power, monolith)), ManaPool.empty(), null);
        ManaLoop loop = sequencer.manaLoop(state, t.one, monolith).orElseThrow();
        GameState asked = sequencer.beginRound(loop, state, t.one).state();
        GameState answered = castOnly(asked, t.two, disenchant, power);
        answered = sequencer.pass(sequencer.pass(answered, t.two).state(), t.one).state();
        assertFalse(answered.players().get(t.one).battlefield().contains(power));
        assertEquals(1, answered.stack().size());
        answered = sequencer.pass(sequencer.pass(answered, t.one).state(), t.two).state();
        assertFalse(answered.cardInstances().get(monolith).tapped());
        assertEquals(2, answered.players().get(t.one).manaPool().total());
        assertTrue(sequencer.manaLoop(answered, t.one, monolith).isEmpty());
    }

    /** All seven cards are drawn first. Then each trigger waits on the stack, and there is time for a Bolt before each of them. */
    @Test
    void underworldDreamsAfterWheelOfFortuneCanBeAnsweredBetweenTheTriggers() {
        mine("Underworld Dreams");
        UUID wheel = hand(t.one, "Wheel of Fortune");
        for (int card = 0; card < 12; card++) for (PlayerId player : List.of(t.one, t.two)) add(player, Zone.LIBRARY, "Lightning Bolt");
        GameState state = main();
        state = castX(state, t.one, wheel, null, 0);
        state = sequencer.pass(sequencer.pass(state, t.one).state(), t.two).state();
        assertEquals(7, state.players().get(t.two).hand().size());
        assertEquals(7, state.stack().size());
        assertEquals(20, life(state, t.two));
        state = sequencer.pass(sequencer.pass(state, t.one).state(), t.two).state();
        assertEquals(19, life(state, t.two));
        assertEquals(6, state.stack().size());
        state = sequencer.pass(state, t.one).state();
        UUID bolt = state.players().get(t.two).hand().getFirst();
        state = castOnly(state, t.two, bolt, t.one.value());
        state = sequencer.pass(sequencer.pass(state, t.two).state(), t.one).state();
        assertEquals(17, life(state, t.one));
        assertEquals(19, life(state, t.two));
        assertEquals(6, state.stack().size());
    }

    /** The owner's example: with six life against three, four of the seven triggers are taken, and then the Bolt wins with two life left. */
    @Test
    void aBoltBetweenTheTriggersOfUnderworldDreamsWinsTheGame() {
        mine("Underworld Dreams");
        add(t.two, Zone.BATTLEFIELD, "Mountain");
        UUID wheel = hand(t.one, "Wheel of Fortune");
        for (int card = 0; card < 12; card++) for (PlayerId player : List.of(t.one, t.two)) add(player, Zone.LIBRARY, "Lightning Bolt");
        GameState state = withLife(withLife(main(), t.one, 3), t.two, 6);
        state = castX(state, t.one, wheel, null, 0);
        state = pools(sequencer.pass(sequencer.pass(state, t.one).state(), t.two).state(), ManaPool.empty(), null);
        AutoPass autoPass = new AutoPass(new LegalChoices(sequencer));
        for (int left = 7; left > 3; left--) {
            assertEquals(left, state.stack().size());
            state = sequencer.pass(state, t.one).state();
            // With a Mountain and a Bolt, the player is asked before each trigger, in both modes.
            for (StopMode mode : StopMode.values()) assertFalse(autoPass.passes(state, t.two, PlayerStopPreferences.none(), mode, false));
            state = sequencer.pass(state, t.two).state();
        }
        assertEquals(2, life(state, t.two));
        assertEquals(GameStatus.ACTIVE, state.status());
        state = sequencer.pass(state, t.one).state();
        state = castOnly(state, t.two, state.players().get(t.two).hand().getFirst(), t.one.value());
        assertEquals(4, state.stack().size());
        state = sequencer.pass(sequencer.pass(state, t.two).state(), t.one).state();
        assertEquals(0, life(state, t.one));
        assertEquals(2, life(state, t.two));
        assertNotEquals(GameStatus.ACTIVE, state.status());
    }

    private static GameState withLife(GameState state, PlayerId player, int life) {
        Map<PlayerId, PlayerState> players = new HashMap<>(state.players());
        players.put(player, players.get(player).withLifeTotal(life));
        return state.next(players, state.cardInstances(), state.stack(), state.step(), state.priority());
    }
}
