package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.CardPool;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Cards that are in the game because cubes want them. Each is played once, with what it says on it. */
class CubeCardsTest extends CardRulesTest {
    private static final CardCatalog ALL = CardCatalog.load(true);

    @Override
    CardCatalog catalog() { return ALL; }

    /** In a game that was set up with the newer cards. */
    @Override
    GameState main() { return withPool(super.main()); }

    private GameState withPool(GameState state) {
        return state.withScheduled(state.scheduled().with(edit -> edit.facts.add(new Scheduled.Fact(GameSetup.POOL, t.one, null, null, CardPool.PREMODERN.ordinal()))));
    }

    /** Goes on until nothing waits, with these answers in order and then with as little as possible. */
    @SafeVarargs
    private final GameState run(GameState state, List<UUID>... answers) {
        GameState next = state;
        for (int asked = 0; (!next.stack().isEmpty() || sequencer.pendingChoice(next).isPresent()) && next.status() == GameStatus.ACTIVE; ) {
            var choice = sequencer.pendingChoice(next).orElse(null);
            if (choice == null) next = pass(next);
            else next = sequencer.choose(rich(next), choice.playerId(), asked < answers.length ? answers[asked++] : choice.options().subList(0, choice.minimum())).state();
        }
        return next;
    }

    /** From the untap step to the main phase of the first player, with these answers in order. */
    @SafeVarargs
    private final GameState upkeep(List<UUID>... answers) {
        t.library(t.one, 6);
        t.library(t.two, 6);
        GameState next = withPool(sequencer.start(t.state(1, GameStep.UNTAP)).state());
        for (int asked = 0; next.step() != GameStep.PRECOMBAT_MAIN; ) {
            var choice = sequencer.pendingChoice(next).orElse(null);
            if (choice == null) next = pass(next);
            else next = sequencer.choose(rich(next), choice.playerId(), asked < answers.length ? answers[asked++] : choice.options().subList(0, choice.minimum())).state();
        }
        return rich(next);
    }

    private LegalAction way(GameState state, UUID card, String part) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        return new LegalChoices(sequencer).actions(state, player).stream().filter(action -> action.cardId().equals(card) && action.ability() != null && action.ability().contains(part))
                .findFirst().orElseThrow(() -> new AssertionError("Cannot be used: " + part));
    }

    private boolean can(GameState state, UUID card, String part) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        return new LegalChoices(sequencer).actions(state, player).stream().anyMatch(action -> action.cardId().equals(card) && action.ability() != null && action.ability().contains(part));
    }

    /** Uses the ability with this in its key. */
    private GameState act(GameState state, UUID card, String part, UUID... targets) { return actX(state, card, part, 0, targets); }

    private GameState actX(GameState state, UUID card, String part, int x, UUID... targets) {
        PlayerId player = state.priority().playerWithPriority().orElseThrow();
        String key = state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId()).abilities().stream().filter(one -> one.contains(part)
                && (one.startsWith("activated:") || one.startsWith("cycling:"))).findFirst().orElseThrow();
        String ability = key.startsWith("cycling:") ? way(state, card, "draw").ability() : key;
        return sequencer.activateAbility(rich(state), player, card, ability, List.of(targets), x).state();
    }

    private GameState spell(UUID card, UUID target) { return cast(main(), t.one, card, target); }

    private GameState flashback(UUID card, UUID... targets) {
        GameState main = main();
        return sequencer.castSpell(main, t.one, card, way(main, card, "flashback:").ability(), List.of(targets), 0, List.of()).state();
    }

    private static List<UUID> pick(UUID... cards) { return List.of(cards); }
    private UUID grave(String name) { return add(t.one, Zone.GRAVEYARD, name); }
    private UUID deck(String name) { return add(t.one, Zone.LIBRARY, name); }
    private void graveyard(int count) { for (int i = 0; i < count; i++) grave("Mountain"); }
    private static int hand(GameState state, PlayerId player) { return state.players().get(player).hand().size(); }
    private static ManaPool pool(GameState state, PlayerId player) { return state.players().get(player).manaPool(); }
    private boolean has(GameState state, UUID card, String ability) { return sequencer.project(state).characteristics(card).abilities().contains(ability); }
    private static UUID option(String label) { return Effects.optionId(label); }
    private static void on(GameState state, UUID... cards) { for (UUID card : cards) assertEquals(Zone.BATTLEFIELD, zone(state, card)); }
    private static void dead(GameState state, UUID... cards) { for (UUID card : cards) assertEquals(Zone.GRAVEYARD, zone(state, card)); }
    private static void held(GameState state, UUID... cards) { for (UUID card : cards) assertEquals(Zone.HAND, zone(state, card)); }

    private List<String> tokenNames(GameState state) {
        return tokens(state).stream().map(id -> sequencer.project(state).characteristics(id)).map(c -> c.name() + " " + c.power() + "/" + c.toughness()).sorted().toList();
    }

    /** What a player reads when there is more than one thing to do with a card. */
    @Test
    void everyAbilityIsDescribedByItsOwnLine() {
        for (var card : ALL.all()) {
            if (CATALOG.find(card.name()).isPresent()) continue;
            List<ActivatedAbility> abilities = ActivatedAbility.all(card.abilities());
            List<String> lines = abilities.stream().map(ability -> ability.text(card.oracleText(), card.abilities())).toList();
            assertFalse(lines.contains(null), card.name() + " " + lines);
            assertEquals(abilities.size(), new HashSet<>(lines).size(), card.name() + " " + lines);
        }
    }

    // Mana

    @Test
    void creaturesAndArtifactsTapForMana() {
        for (var one : Map.of("Fyndhorn Elves", "G", "Heart Warden", "G", "Werebear", "G", "Sky Diamond", "U", "Worn Powerstone", "CC").entrySet()) {
            UUID card = mine(one.getKey());
            GameState main = main();
            GameState used = sequencer.activateManaAbility(empty(main, t.one), t.one, card, sequencer.manaAbilities(main, card).getFirst()).state();
            assertEquals(ManaPool.of(one.getValue()), pool(used, t.one), one.getKey());
        }
    }

    @Test
    void someManaRocksAndLandsEnterTapped() {
        for (String name : List.of("Sky Diamond", "Worn Powerstone")) {
            UUID card = hand(t.one, name);
            assertTrue(resolve(spell(card, null)).cardInstances().get(card).tapped(), name);
        }
        for (String name : List.of("Faerie Conclave", "Treetop Village", "Rocky Tar Pit")) {
            UUID card = hand(t.one, name);
            assertTrue(sequencer.playLand(main(), t.one, card).state().cardInstances().get(card).tapped(), name);
        }
    }

    @Test
    void manaForEachPermanent() {
        UUID rofellos = mine("Rofellos, Llanowar Emissary"), priest = mine("Priest of Titania"), cradle = mine("Gaea's Cradle"), sanctum = mine("Serra's Sanctum");
        mine("Forest");
        mine("Forest");
        theirs("Forest");
        theirs("Fyndhorn Elves");
        mine("Glorious Anthem");
        GameState main = empty(main(), t.one);
        assertEquals(ManaPool.of("GG"), made(main, rofellos));
        assertEquals(ManaPool.of("GGG"), made(main, priest), "Elves of everybody");
        assertEquals(ManaPool.of("GG"), made(main, cradle));
        assertEquals(ManaPool.of("W"), made(main, sanctum));
    }

    /** What the ability adds to an empty pool; it does not use the stack. */
    @SafeVarargs
    private final ManaPool made(GameState state, UUID card, List<UUID>... answers) {
        String key = state.cardDefinitions().get(state.cardInstances().get(card).cardDefinitionId()).abilities().stream().filter(one -> one.contains("add_mana")).findFirst().orElseThrow();
        GameState used = sequencer.activateAbility(state, t.one, card, key, List.of(), 0).state();
        for (List<UUID> answer : answers) used = choose(used, answer.toArray(UUID[]::new));
        assertTrue(used.stack().isEmpty());
        return pool(used, t.one);
    }

    @Test
    void manaForSacrifices() {
        UUID altar = mine("Phyrexian Altar"), tower = mine("Phyrexian Tower"), adnate = mine("Soldevi Adnate"), giant = mine("Hill Giant"), knight = mine("Black Knight");
        GameState main = empty(main(), t.one);
        assertEquals(ManaPool.of("R"), made(main, altar, pick(giant), pick(option("red"))));
        assertEquals(ManaPool.of("BB"), made(main, tower, pick(giant)));
        assertEquals(ManaPool.of("BB"), made(main, adnate, pick(knight)), "The mana value of the knight");
        assertThrows(GameRuleViolation.class, () -> made(main, adnate, pick(giant)), "Only a black or artifact creature");
    }

    @Test
    void manaForCards() {
        UUID witch = mine("Bog Witch"), worker = mine("Metalworker"), thrown = hand(t.one, "Hill Giant"), ring = hand(t.one, "Sol Ring"), orb = hand(t.one, "Winter Orb");
        GameState main = main();
        GameState revealed = sequencer.activateAbility(empty(main, t.one), t.one, worker, null, List.of(), 0).state();
        assertEquals(Set.of(ring, orb), new HashSet<>(sequencer.pendingChoice(revealed).orElseThrow().options()));
        assertEquals(ManaPool.of("CCCC"), pool(choose(revealed, ring, orb), t.one));
        GameState discarded = choose(sequencer.activateAbility(pools(main, ManaPool.of("B"), t.one), t.one, witch, null, List.of(), 0).state(), thrown);
        assertEquals(ManaPool.of("BBB"), pool(discarded, t.one));
        dead(discarded, thrown);
    }

    @Test
    void songsOfTheDamnedAndCathodion() {
        UUID songs = hand(t.one, "Songs of the Damned"), cathodion = mine("Cathodion"), bolt = hand(t.one, "Lightning Bolt");
        grave("Hill Giant");
        grave("Grizzly Bears");
        grave("Mountain");
        GameState main = pools(main(), ManaPool.of("B"), t.one);
        assertEquals(ManaPool.of("BB"), pool(resolve(castIn(main, t.one, songs, null, 0)), t.one));
        assertEquals(ManaPool.of("CCC"), pool(resolve(castIn(pools(main, ManaPool.of("R"), t.one), t.one, bolt, cathodion, 0)), t.one));
    }

    @Test
    void gemstoneMineIsSacrificedAfterThree() {
        UUID mine = hand(t.one, "Gemstone Mine");
        GameState state = sequencer.playLand(main(), t.one, mine).state();
        assertEquals(3, state.cardInstances().get(mine).counters("mining"));
        for (int left = 2; left >= 0; left--) {
            state = Zones.withCard(state, state.cardInstances().get(mine).withTapped(false));
            state = choose(sequencer.activateAbility(empty(state, t.one), t.one, mine, null, List.of(), 0).state(), option("blue"));
            assertEquals(ManaPool.of("U"), pool(state, t.one));
            if (left > 0) assertEquals(left, state.cardInstances().get(mine).counters("mining"));
        }
        dead(state, mine);
    }

    @Test
    void shivanReefHurtsOnlyForColors() {
        UUID reef = mine("Shivan Reef");
        GameState main = empty(main(), t.one);
        Map<String, Integer> lives = new TreeMap<>();
        for (ManaAbility ability : sequencer.manaAbilities(main, reef)) lives.put(ability.mana(), life(sequencer.activateManaAbility(main, t.one, reef, ability).state(), t.one));
        assertEquals(Map.of("C", 20, "R", 19, "U", 19), lives);
    }

    // Spells that answer something

    @Test
    void theOwnerOfTheSpellCanPayForManaLeakAndMiscalculation() {
        for (String name : List.of("Mana Leak", "Miscalculation")) {
            UUID bolt = hand(t.one, "Lightning Bolt"), leak = hand(t.two, name);
            GameState cast = pass(spell(bolt, t.two.value()));
            GameState asked = resolveTop(castOnly(cast, t.two, leak, cast.stack().getLast().objectId()));
            GameState paid = resolve(sequencer.choose(rich(asked), t.one, pick(leak)).state());
            assertEquals(17, life(paid, t.two), name);
            assertEquals(20, life(resolve(answerWith(asked, List.of())), t.two), name);
        }
    }

    @Test
    void counterspells() {
        UUID bolt = hand(t.one, "Lightning Bolt"), recall = hand(t.one, "Ancestral Recall"), ring = hand(t.one, "Winter Orb");
        UUID absorb = hand(t.two, "Absorb"), gainsay = hand(t.two, "Gainsay"), illumination = hand(t.two, "Illumination");
        GameState main = main();
        GameState bolted = pass(cast(main, t.one, bolt, t.two.value()));
        assertEquals(23, life(resolve(cast(bolted, t.two, absorb, bolted.stack().getLast().objectId())), t.two));
        assertThrows(GameRuleViolation.class, () -> cast(bolted, t.two, gainsay, bolted.stack().getLast().objectId()));
        assertThrows(GameRuleViolation.class, () -> cast(bolted, t.two, illumination, bolted.stack().getLast().objectId()));
        GameState drawing = pass(cast(main, t.one, recall, t.one.value()));
        assertEquals(hand(drawing, t.one), hand(resolve(cast(drawing, t.two, gainsay, drawing.stack().getLast().objectId())), t.one));
        GameState orb = pass(cast(main, t.one, ring, null));
        GameState lit = resolve(cast(orb, t.two, illumination, orb.stack().getLast().objectId()));
        dead(lit, ring);
        assertEquals(22, life(lit, t.one), "Its controller gains its mana value");
    }

    @Test
    void removal() {
        UUID land = theirs("Mountain"), knight = theirs("Black Knight"), giant = theirs("Hill Giant"), orb = theirs("Winter Orb");
        UUID vindicate = hand(t.one, "Vindicate"), terminate = hand(t.one, "Terminate"), pillage = hand(t.one, "Pillage");
        GameState main = main();
        dead(resolve(cast(main, t.one, vindicate, land)), land);
        dead(resolve(cast(main, t.one, terminate, giant)), giant);
        dead(resolve(cast(main, t.one, pillage, land)), land);
        dead(resolve(cast(main, t.one, pillage, orb)), orb);
        assertThrows(GameRuleViolation.class, () -> cast(main, t.one, pillage, knight));
    }

    @Test
    void terminateGetsPastRegeneration() {
        UUID boa = theirs("River Boa"), terminate = hand(t.one, "Terminate"), vindicate = hand(t.one, "Vindicate");
        GameState shielded = resolve(act(pass(main()), boa, "regenerate"));
        assertEquals(t.one, shielded.activePlayerId());
        GameState mine = shielded.priority().playerWithPriority().orElseThrow().equals(t.one) ? shielded : pass(shielded);
        on(resolve(cast(mine, t.one, vindicate, boa)), boa);
        dead(resolve(cast(mine, t.one, terminate, boa)), boa);
    }

    @Test
    void theVictimOfAnEdictChooses() {
        UUID edict = hand(t.one, "Diabolic Edict"), giant = theirs("Hill Giant"), bears = theirs("Grizzly Bears"), own = mine("Hill Giant");
        GameState asked = resolveTop(spell(edict, t.two.value()));
        assertEquals(t.two, sequencer.pendingChoice(asked).orElseThrow().playerId());
        GameState done = resolve(choose(asked, bears));
        dead(done, bears);
        on(done, giant, own);
    }

    @Test
    void artifactMutationMakesSaprolings() {
        UUID mutation = hand(t.one, "Artifact Mutation"), orb = theirs("Winter Orb");
        GameState done = resolve(spell(mutation, orb));
        dead(done, orb);
        assertEquals(List.of("Saproling 1/1", "Saproling 1/1"), tokenNames(done));
    }

    @Test
    void perniciousDeedCountsManaValue() {
        UUID deed = mine("Pernicious Deed"), ring = theirs("Sol Ring"), bears = mine("Grizzly Bears"), moon = theirs("Bad Moon"), giant = theirs("Hill Giant"), land = theirs("Mountain");
        GameState done = resolve(actX(main(), deed, "destroy_all", 2));
        dead(done, deed, ring, bears, moon);
        on(done, giant, land);
    }

    // Permanents that are given up

    @Test
    void sealsAndSimilar() {
        UUID fire = mine("Seal of Fire"), cleansing = mine("Seal of Cleansing"), silence = mine("Aura of Silence"), orb = theirs("Winter Orb"), moon = theirs("Bad Moon");
        GameState main = main();
        assertEquals(18, life(resolve(act(main, fire, "damage", t.two.value())), t.two));
        dead(resolve(act(main, cleansing, "destroy", moon)), cleansing, moon);
        dead(resolve(act(main, silence, "destroy", orb)), silence, orb);
    }

    @Test
    void auraOfSilenceTaxesOnlyTheOpponent() {
        mine("Aura of Silence");
        UUID own = hand(t.one, "Sol Ring"), ring = hand(t.two, "Sol Ring"), bolt = hand(t.two, "Lightning Bolt");
        GameState main = main();
        assertEquals(1, price(main, t.one, own));
        assertEquals(3, price(main, t.two, ring));
        assertEquals(1, price(main, t.two, bolt));
    }

    private int price(GameState state, PlayerId player, UUID card) { return SpellEngine.spellCosts(state, sequencer.project(state), player, card, null, 0, 0).getFirst().manaValue(); }

    @Test
    void sacrificesOfCreatures() {
        UUID giant = mine("Hill Giant"), bears = theirs("Grizzly Bears"), knight = theirs("Black Knight");
        UUID attrition = mine("Attrition"), assassin = mine("Stronghold Assassin"), bombardment = mine("Goblin Bombardment"), feeder = mine("Carrion Feeder"), lord = mine("Phyrexian Plaguelord");
        GameState main = main();
        for (UUID killer : List.of(attrition, assassin)) {
            dead(run(act(main, killer, "destroy", bears), pick(giant)), bears, giant);
            assertThrows(GameRuleViolation.class, () -> act(main, killer, "destroy", knight), "Only nonblack");
        }
        assertEquals(19, life(run(act(main, bombardment, "damage", t.two.value()), pick(giant)), t.two));
        assertSize(run(act(main, feeder, "add_counters"), pick(giant)), feeder, 2, 2);
        dead(run(act(main, lord, "-4/-4", bears)), bears, lord);
        assertSize(run(act(main, lord, "-1/-1", bears), pick(giant)), bears, 1, 1);
    }

    @Test
    void carrionFeederCannotBlock() {
        UUID giant = mine("Hill Giant"), feeder = theirs("Carrion Feeder"), bears = theirs("Grizzly Bears");
        GameState attacked = attack(giant);
        assertThrows(GameRuleViolation.class, () -> blocks(attacked, Map.of(feeder, giant)));
        assertDoesNotThrow(() -> blocks(attacked, Map.of(bears, giant)));
    }

    @Test
    void sacrificesOfGoblins() {
        UUID goblin = mine("Mogg Fanatic"), giant = mine("Hill Giant"), bears = theirs("Grizzly Bears"), enemy = theirs("Mogg Fanatic");
        UUID dealer = mine("Arms Dealer"), sledder = mine("Goblin Sledder"), raider = mine("Mogg Raider"), lookout = mine("Goblin Lookout"), turncoat = mine("Goblin Turncoat");
        GameState main = main();
        dead(run(act(main, dealer, "damage", bears), pick(goblin)), bears, goblin);
        assertSize(run(act(main, sledder, "+1/+1", giant), pick(goblin)), giant, 4, 4);
        assertSize(run(act(main, raider, "+1/+1", giant), pick(goblin)), giant, 4, 4);
        GameState pumped = run(act(main, lookout, "+2/+0"), pick(goblin));
        assertSize(pumped, dealer, 3, 1);
        assertSize(pumped, enemy, 3, 1);
        assertSize(pumped, giant, 3, 3);
        GameState shielded = run(act(main, turncoat, "regenerate"), pick(goblin));
        on(shielded, turncoat);
        dead(shielded, goblin);
    }

    @Test
    void goblinTurncoatSurvivesWithItsShield() {
        UUID turncoat = mine("Goblin Turncoat"), goblin = mine("Mogg Fanatic"), vindicate = hand(t.one, "Vindicate");
        on(resolve(cast(run(act(main(), turncoat, "regenerate"), pick(goblin)), t.one, vindicate, turncoat)), turncoat);
    }

    @Test
    void sacrificesForCards() {
        UUID giant = mine("Hill Giant"), good = mine("Greater Good"), altar = mine("Altar of Dementia"), warden = mine("Heart Warden");
        UUID a = hand(t.one, "Mountain"), b = hand(t.one, "Forest"), c = hand(t.one, "Swamp");
        GameState main = main();
        int before = hand(main, t.one);
        GameState drawn = run(act(main, good, "draw"), pick(giant), pick(a, b, c));
        dead(drawn, giant, a, b, c);
        assertEquals(before, hand(drawn, t.one), "Three for its power, and three are discarded");
        GameState milled = run(act(main, altar, "mill", t.two.value()), pick(giant));
        assertEquals(3, milled.players().get(t.two).graveyard().size());
        GameState warm = run(act(main, warden, "draw"));
        dead(warm, warden);
        assertEquals(before + 1, hand(warm, t.one));
    }

    @Test
    void sacrificesOfLands() {
        UUID mountain = mine("Mountain"), bowl = mine("Dust Bowl"), trenches = mine("Goblin Trenches"), basic = theirs("Swamp"), dual = theirs("Badlands");
        GameState main = main();
        dead(run(act(main, bowl, "destroy", dual), pick(mountain)), dual, mountain);
        assertThrows(GameRuleViolation.class, () -> act(main, bowl, "destroy", basic));
        GameState soldiers = run(act(main, trenches, "create"), pick(mountain));
        assertEquals(List.of("Goblin Soldier 1/1", "Goblin Soldier 1/1"), tokenNames(soldiers));
        assertEquals(Set.of("R", "W"), sequencer.project(soldiers).characteristics(tokens(soldiers).getFirst()).colors());
    }

    @Test
    void strandsOfNightCostsLifeAndASwamp() {
        UUID strands = mine("Strands of Night"), swamp = mine("Swamp"), mountain = mine("Mountain"), giant = grave("Hill Giant");
        GameState done = run(act(main(), strands, "battlefield", giant));
        on(done, giant, mountain);
        dead(done, swamp);
        assertEquals(18, life(done, t.one));
    }

    // Discarding for an effect

    @Test
    void discardForSize() {
        UUID mongrel = mine("Wild Mongrel"), tribe = mine("Tireless Tribe"), atog = mine("Psychatog"), amoeba = mine("Aquamoeba"), imp = mine("Putrid Imp"), card = hand(t.one, "Hill Giant");
        grave("Mountain");
        grave("Mountain");
        GameState main = main();
        GameState dog = run(act(main, mongrel, "+1/+1"), pick(option("blue")));
        assertSize(dog, mongrel, 3, 3);
        assertEquals(Set.of("U"), sequencer.project(dog).characteristics(mongrel).colors());
        assertEquals(Set.of("G"), sequencer.project(nextTurn(dog)).characteristics(mongrel).colors());
        assertSize(run(act(main, tribe, "+0/+4"), pick(card)), tribe, 1, 5);
        assertSize(run(act(main, atog, "discard"), pick(card)), atog, 2, 3);
        GameState eaten = run(act(main, atog, "grave"));
        assertSize(eaten, atog, 2, 3);
        assertTrue(eaten.players().get(t.one).graveyard().isEmpty());
        assertSize(run(act(main, amoeba, "switch"), pick(card)), amoeba, 3, 1);
        assertTrue(has(run(act(main, imp, "flying"), pick(card)), imp, "flying"));
    }

    @Test
    void spellshapers() {
        UUID card = hand(t.one, "Mountain"), giant = grave("Hill Giant"), moon = theirs("Bad Moon"), ring = theirs("Sol Ring");
        UUID undertaker = mine("Undertaker"), witness = mine("Devout Witness"), strider = mine("Dawnstrider"), maker = mine("Toymaker");
        GameState main = main();
        held(run(act(main, undertaker, "return", giant), pick(card)), giant);
        dead(run(act(main, witness, "destroy", moon), pick(card)), moon, card);
        GameState toy = run(act(main, maker, "type+Creature", ring), pick(card));
        assertSize(toy, ring, 1, 1);
        assertTrue(sequencer.project(toy).characteristics(ring).cardTypes().containsAll(Set.of("Artifact", "Creature")));
        assertEquals(20, life(nextTurn(attackFrom(run(act(main, strider, "prevent"), pick(card)), undertaker)), t.two), "No combat damage this turn");
    }

    @Test
    void compulsionAndTheClusterOfEverybody() {
        UUID compulsion = mine("Compulsion"), cluster = mine("Saproling Cluster"), card = hand(t.one, "Mountain"), other = hand(t.two, "Mountain");
        GameState main = main();
        int before = hand(main, t.one);
        assertEquals(before, hand(run(act(main, compulsion, "discard"), pick(card)), t.one));
        GameState given = run(act(main, compulsion, "sacrifice"));
        assertEquals(before + 1, hand(given, t.one));
        dead(given, compulsion);
        GameState theirsToo = run(act(pass(main), cluster, "create"), pick(other));
        assertEquals(t.two, theirsToo.cardInstances().get(tokens(theirsToo).getFirst()).controllerId());
    }

    @Test
    void artifactsThatLiveOnDiscards() {
        UUID gnomes = mine("Patchwork Gnomes"), automaton = hand(t.one, "Mindless Automaton"), card = hand(t.one, "Mountain"), vindicate = hand(t.one, "Vindicate");
        GameState cast = resolve(spell(automaton, null));
        assertSize(cast, automaton, 2, 2);
        assertSize(run(act(cast, automaton, "add_counters"), pick(card)), automaton, 3, 3);
        GameState drained = run(act(cast, automaton, "remove"));
        dead(drained, automaton);
        assertEquals(hand(cast, t.one) + 1, hand(drained, t.one));
        on(resolve(cast(run(act(cast, gnomes, "regenerate"), pick(card)), t.one, vindicate, gnomes)), gnomes);
    }

    @Test
    void masticoreEatsACardOrDies() {
        UUID masticore = mine("Masticore"), card = hand(t.one, "Mountain"), bears = theirs("Grizzly Bears");
        GameState fed = upkeep(pick(card));
        on(fed, masticore);
        dead(fed, card);
        GameState shot = run(act(run(act(fed, masticore, "damage", bears)), masticore, "damage", bears));
        dead(shot, bears);
        dead(upkeep(List.of()), masticore);
    }

    // Cards from the library, hand and graveyard

    @Test
    void drawingAndDiscarding() {
        UUID a = hand(t.one, "Mountain"), b = hand(t.one, "Forest");
        UUID catalog = hand(t.one, "Catalog"), study = hand(t.one, "Careful Study"), search = hand(t.one, "Frantic Search"), looter = mine("Merfolk Looter"), broker = mine("Cephalid Broker"), desires = mine("Unfulfilled Desires");
        GameState main = main();
        int before = hand(main, t.one);
        assertEquals(before, hand(run(cast(main, t.one, catalog, null), pick(a)), t.one), "The spell itself, two cards, and one discarded");
        assertEquals(before - 1, hand(run(cast(main, t.one, study, null), pick(a, b)), t.one));
        assertEquals(before, hand(run(act(main, looter, "draw"), pick(a)), t.one));
        assertEquals(before, hand(run(act(main, broker, "draw", t.one.value()), pick(a, b)), t.one));
        GameState desired = run(act(main, desires, "draw"), pick(b));
        assertEquals(before, hand(desired, t.one));
        assertEquals(19, life(desired, t.one));
        dead(desired, b);
        UUID land = mine("Island"), other = theirs("Island");
        GameState tapped = main();
        for (UUID one : List.of(land, other)) tapped = Zones.withCard(tapped, tapped.cardInstances().get(one).withTapped(true));
        GameState searched = run(cast(tapped, t.one, search, null), pick(a, b), pick(land, other));
        assertFalse(searched.cardInstances().get(land).tapped() || searched.cardInstances().get(other).tapped(), "Any lands");
    }

    @Test
    void brainstormPutsTwoBackInTheOrderThatIsChosen() {
        UUID storm = hand(t.one, "Brainstorm"), a = hand(t.one, "Mountain"), b = hand(t.one, "Forest");
        GameState done = run(spell(storm, null), pick(a, b), pick(b, a));
        assertEquals(List.of(b, a), done.players().get(t.one).library().subList(0, 2));
    }

    @Test
    void mentalNoteMillsBeforeItDraws() {
        UUID note = hand(t.one, "Mental Note");
        GameState main = main();
        List<UUID> library = main.players().get(t.one).library();
        GameState done = resolve(cast(main, t.one, note, null));
        dead(done, library.get(0), library.get(1));
        held(done, library.get(2));
    }

    @Test
    void tutorsToTheTop() {
        UUID mystical = hand(t.one, "Mystical Tutor"), enlightened = hand(t.one, "Enlightened Tutor"), grove = mine("Sterling Grove");
        UUID bolt = deck("Lightning Bolt"), ring = deck("Sol Ring"), moon = deck("Bad Moon"), giant = deck("Hill Giant");
        GameState main = main();
        GameState asked = resolveTop(cast(main, t.one, mystical, null));
        assertEquals(List.of(bolt), sequencer.pendingChoice(asked).orElseThrow().options());
        assertEquals(bolt, run(asked, pick(bolt)).players().get(t.one).library().getFirst());
        GameState light = resolveTop(cast(main, t.one, enlightened, null));
        assertEquals(Set.of(ring, moon), new HashSet<>(sequencer.pendingChoice(light).orElseThrow().options()));
        assertEquals(ring, run(light, pick(ring)).players().get(t.one).library().getFirst());
        GameState found = run(act(main, grove, "choose_library"), pick(moon));
        assertEquals(moon, found.players().get(t.one).library().getFirst());
        dead(found, grove);
        assertEquals(Zone.LIBRARY, zone(found, giant));
    }

    @Test
    void sterlingGroveProtectsOtherEnchantments() {
        UUID grove = mine("Sterling Grove"), moon = mine("Bad Moon"), ring = mine("Sol Ring");
        GameState main = main();
        assertTrue(has(main, moon, "shroud"));
        assertFalse(has(main, grove, "shroud") || has(main, ring, "shroud"));
    }

    @Test
    void tutorsToTheHand() {
        UUID survival = mine("Survival of the Fittest"), wayfarer = mine("Weathered Wayfarer"), creature = hand(t.one, "Grizzly Bears"), land = hand(t.one, "Mountain");
        UUID giant = deck("Hill Giant"), tower = deck("Phyrexian Tower");
        GameState main = main();
        GameState found = run(act(main, survival, "discard"), pick(giant));
        held(found, giant, land);
        dead(found, creature);
        assertThrows(GameRuleViolation.class, () -> act(main, wayfarer, "choose_library"), "Nobody controls more lands");
        theirs("Mountain");
        held(run(act(main(), wayfarer, "choose_library"), pick(tower)), tower);
    }

    @Test
    void creaturesThatFetchCards() {
        UUID matron = hand(t.one, "Goblin Matron"), empath = hand(t.one, "Fierce Empath"), herald = mine("Wirewood Herald"), elder = mine("Yavimaya Elder"), vindicate = hand(t.one, "Vindicate");
        UUID goblin = deck("Mogg Fanatic"), wurm = deck("Symbiotic Wurm"), elf = deck("Fyndhorn Elves"), forest = deck("Forest"), swamp = deck("Swamp"), dual = deck("Badlands");
        GameState main = main();
        held(run(cast(main, t.one, matron, null), pick(matron), pick(goblin)), goblin);
        assertEquals(Zone.LIBRARY, zone(run(cast(main, t.one, matron, null)), goblin), "You may");
        held(run(cast(main, t.one, empath, null), pick(empath), pick(wurm)), wurm);
        held(run(cast(main, t.one, vindicate, herald), pick(herald), pick(elf)), elf);
        GameState lands = run(cast(main, t.one, vindicate, elder), pick(elder), pick(forest, swamp));
        held(lands, forest, swamp);
        assertEquals(Zone.LIBRARY, zone(lands, dual));
        assertEquals(hand(main, t.one) + 3, hand(run(act(main, elder, "draw"), pick(elder), pick(forest, swamp)), t.one));
    }

    @Test
    void landsFromTheLibrary() {
        UUID forest = deck("Forest"), plains = deck("Plains"), island = deck("Island"), swamp = deck("Swamp"), dual = deck("Savannah"), tower = deck("Phyrexian Tower");
        UUID strand = mine("Flooded Strand"), delta = mine("Polluted Delta"), heath = mine("Windswept Heath"), pit = mine("Rocky Tar Pit");
        UUID lore = hand(t.one, "Nature's Lore"), rotation = hand(t.one, "Crop Rotation"), granger = hand(t.one, "Yavimaya Granger");
        GameState main = main();
        for (var one : Map.of(strand, Set.of(plains, island, dual), delta, Set.of(island, swamp), heath, Set.of(forest, plains, dual)).entrySet()) {
            GameState asked = resolve(act(main, one.getKey(), "choose_library"));
            List<UUID> options = sequencer.pendingChoice(asked).orElseThrow().options();
            for (UUID land : List.of(forest, plains, island, swamp, dual, tower)) assertEquals(one.getValue().contains(land), options.contains(land));
            assertEquals(19, life(asked, t.one));
        }
        GameState asked = resolve(act(main, pit, "choose_library"));
        assertEquals(20, life(asked, t.one));
        on(run(asked, pick(swamp)), swamp);
        on(run(cast(main, t.one, lore, null), pick(dual)), dual);
        GameState rotated = run(cast(main, t.one, rotation, null), pick(pit), pick(tower));
        on(rotated, tower);
        dead(rotated, pit);
        GameState ranged = run(cast(main, t.one, granger, null), pick(granger), pick(forest));
        assertTrue(ranged.cardInstances().get(forest).tapped());
        on(ranged, forest);
    }

    @Test
    void farWanderingsFindsMoreWithThreshold() {
        UUID far = hand(t.one, "Far Wanderings"), a = deck("Forest"), b = deck("Swamp"), c = deck("Island");
        graveyard(6);
        GameState one = resolveTop(spell(far, null));
        assertEquals(1, sequencer.pendingChoice(one).orElseThrow().maximum());
        graveyard(1);
        GameState three = run(spell(far, null), pick(a, b, c));
        on(three, a, b, c);
        assertTrue(three.cardInstances().get(b).tapped());
    }

    @Test
    void rebelsFindRebels() {
        UUID sergeant = mine("Ramosian Sergeant"), falcon = mine("Defiant Falcon"), sivvi = mine("Lin Sivvi, Defiant Hero"), old = grave("Ramosian Sergeant");
        UUID two = deck("Defiant Falcon"), three = deck("Lin Sivvi, Defiant Hero"), one = deck("Ramosian Sergeant");
        GameState main = main();
        assertEquals(Set.of(one, two), new HashSet<>(sequencer.pendingChoice(resolve(act(main, sergeant, "choose_library"))).orElseThrow().options()));
        assertEquals(Set.of(one, two, three), new HashSet<>(sequencer.pendingChoice(resolve(act(main, falcon, "choose_library"))).orElseThrow().options()));
        on(run(actX(main, sivvi, "choose_library", 1), pick(one)), one);
        assertEquals(List.of(one), sequencer.pendingChoice(resolve(actX(main, sivvi, "choose_library", 1))).orElseThrow().options());
        assertEquals(old, run(act(main, sivvi, "bottom", old)).players().get(t.one).library().getLast());
    }

    @Test
    void naturalOrderTradesGreenForGreen() {
        UUID order = hand(t.one, "Natural Order"), bears = mine("Grizzly Bears"), giant = mine("Hill Giant"), force = deck("Verdant Force");
        GameState done = run(spell(order, null), pick(force));
        on(done, force, giant);
        dead(done, bears);
    }

    @Test
    void cardsBackToTheHand() {
        UUID ring = grave("Sol Ring"), moon = grave("Bad Moon"), giant = grave("Hill Giant");
        UUID find = hand(t.one, "Argivian Find"), idealist = hand(t.one, "Monk Idealist"), auramancer = hand(t.one, "Auramancer"), hanna = mine("Hanna, Ship's Navigator"), poet = mine("Tragic Poet"),
                chimes = mine("Crystal Chimes"), diver = mine("Junk Diver"), vindicate = hand(t.one, "Vindicate");
        GameState main = main();
        held(resolve(cast(main, t.one, find, ring)), ring);
        assertThrows(GameRuleViolation.class, () -> cast(main, t.one, find, giant));
        held(run(cast(main, t.one, idealist, null)), moon);
        held(run(cast(main, t.one, auramancer, null), pick(auramancer)), moon);
        held(run(act(main, hanna, "return", ring)), ring);
        held(run(act(main, hanna, "return", moon)), moon);
        dead(run(act(main, poet, "return", moon)), poet);
        held(run(act(main, chimes, "return")), moon);
        GameState crashed = run(cast(main, t.one, vindicate, diver));
        held(crashed, ring);
        dead(crashed, diver);
    }

    @Test
    void creaturesBackToTheBattlefield() {
        UUID giant = grave("Hill Giant"), bears = grave("Grizzly Bears"), wurm = add(t.two, Zone.GRAVEYARD, "Symbiotic Wurm");
        for (String name : List.of("Breath of Life", "Zombify", "Miraculous Recovery", "Reanimate")) {
            UUID card = hand(t.one, name);
            GameState done = run(spell(card, giant));
            on(done, giant);
            assertSize(done, giant, name.startsWith("Mira") ? 4 : 3, name.startsWith("Mira") ? 4 : 3);
            assertEquals(name.equals("Reanimate") ? 16 : 20, life(done, t.one), name);
        }
        UUID reanimate = hand(t.one, "Reanimate"), unearth = hand(t.one, "Unearth"), zombify = hand(t.one, "Zombify");
        GameState main = main();
        GameState stolen = run(cast(main, t.one, reanimate, wurm));
        assertEquals(t.one, stolen.cardInstances().get(wurm).controllerId());
        assertEquals(12, life(stolen, t.one));
        assertThrows(GameRuleViolation.class, () -> cast(main, t.one, zombify, wurm));
        on(run(cast(main, t.one, unearth, bears)), bears);
        assertThrows(GameRuleViolation.class, () -> cast(main, t.one, unearth, giant), "Too large");
    }

    @Test
    void creaturesThatBringBackCreatures() {
        UUID giant = grave("Hill Giant");
        for (String name : List.of("Karmic Guide", "Phyrexian Delver")) {
            UUID card = hand(t.one, name);
            GameState done = run(spell(card, null));
            on(done, giant, card);
            assertEquals(name.startsWith("Phy") ? 16 : 20, life(done, t.one));
        }
        UUID necromancer = mine("Doomed Necromancer");
        GameState main = main();
        GameState doomed = run(act(main, necromancer, "battlefield", giant));
        on(doomed, giant);
        dead(doomed, necromancer);
    }

    @Test
    void bodySnatcherNeedsACreatureCard() {
        UUID snatcher = hand(t.one, "Body Snatcher"), bears = hand(t.one, "Grizzly Bears"), giant = grave("Hill Giant"), vindicate = hand(t.one, "Vindicate");
        GameState main = main();
        assertEquals(Zone.EXILE, zone(run(cast(main, t.one, snatcher, null), List.of()), snatcher));
        GameState kept = run(cast(main, t.one, snatcher, null), pick(bears));
        on(kept, snatcher);
        GameState dying = resolveTop(cast(kept, t.one, vindicate, snatcher));
        GameState done = run(dying, pick(giant));
        on(done, giant);
        assertEquals(Zone.EXILE, zone(done, snatcher));
    }

    @Test
    void borrowedCreaturesAreSacrificedAtTheEnd() {
        UUID sneak = mine("Sneak Attack"), apprentice = mine("Apprentice Necromancer"), giant = hand(t.one, "Hill Giant"), old = grave("Grizzly Bears");
        GameState main = main();
        GameState rushed = run(act(main, sneak, "choose_hand"), pick(giant));
        assertTrue(has(rushed, giant, "haste"));
        dead(nextTurn(rushed), giant);
        GameState raised = run(act(main, apprentice, "battlefield", old));
        assertTrue(has(raised, old, "haste"));
        dead(raised, apprentice);
        on(raised, old);
        dead(nextTurn(raised), old);
    }

    @Test
    void returningInTheUpkeep() {
        UUID squee = grave("Squee, Goblin Nabob");
        held(upkeep(pick(squee)), squee);
        dead(upkeep(), squee);
    }

    @Test
    void reyaRaisesACreature() {
        UUID reya = mine("Reya Dawnbringer"), giant = grave("Hill Giant");
        on(upkeep(pick(reya)), giant);
    }

    @Test
    void genesisIsPaidFor() {
        UUID genesis = grave("Genesis"), giant = grave("Hill Giant");
        GameState paid = upkeep(pick(giant), pick(genesis));
        held(paid, giant);
        dead(paid, genesis);
        dead(upkeep(pick(giant), List.of()), giant);
    }

    @Test
    void volrathsStrongholdPutsACreatureOnTop() {
        UUID hold = mine("Volrath's Stronghold"), giant = grave("Hill Giant");
        assertEquals(giant, run(act(main(), hold, "put_on_top", giant)).players().get(t.one).library().getFirst());
    }

    // Threshold

    @Test
    void creaturesGrowWithSevenCardsInTheGraveyard() {
        UUID bear = mine("Werebear"), enforcer = mine("Mystic Enforcer"), mongoose = mine("Nimble Mongoose"), imp = mine("Putrid Imp");
        graveyard(6);
        GameState six = main();
        assertSize(six, bear, 1, 1);
        assertSize(six, enforcer, 3, 3);
        assertFalse(has(six, imp, "cannot_block"));
        graveyard(1);
        GameState seven = main();
        assertSize(seven, bear, 4, 4);
        assertSize(seven, enforcer, 6, 6);
        assertTrue(has(seven, enforcer, "flying") && has(seven, enforcer, "protection_B") && has(seven, mongoose, "shroud") && has(seven, imp, "cannot_block"));
        assertSize(seven, mongoose, 3, 3);
        assertSize(seven, imp, 2, 2);
    }

    @Test
    void thresholdLands() {
        UUID stadium = mine("Nomad Stadium"), pit = mine("Cabal Pit"), garden = mine("Centaur Garden"), coliseum = mine("Cephalid Coliseum"), giant = theirs("Hill Giant");
        graveyard(6);
        GameState six = main();
        for (UUID land : List.of(stadium, pit, garden, coliseum)) {
            assertThrows(GameRuleViolation.class, () -> act(six, land, "sacrifice"));
            assertEquals(19, life(sequencer.activateManaAbility(six, t.one, land, sequencer.manaAbilities(six, land).getFirst()).state(), t.one));
        }
        graveyard(1);
        GameState main = main();
        assertEquals(24, life(run(act(main, stadium, "gain_life")), t.one));
        assertSize(run(act(main, pit, "-2/-2", giant)), giant, 1, 1);
        assertSize(run(act(main, garden, "+3/+3", giant)), giant, 6, 6);
        GameState drawn = run(act(main, coliseum, "draw", t.two.value()));
        assertEquals(hand(main, t.two), hand(drawn, t.two));
        assertEquals(3, drawn.players().get(t.two).graveyard().size());
    }

    @Test
    void thresholdSpells() {
        UUID rancid = hand(t.one, "Rancid Earth"), wrath = hand(t.one, "Kirtar's Wrath"), land = theirs("Mountain"), elf = theirs("Fyndhorn Elves");
        graveyard(6);
        GameState six = main();
        GameState poor = resolve(cast(six, t.one, rancid, land));
        dead(poor, land);
        on(poor, elf);
        GameState bare = resolve(cast(six, t.one, wrath, null));
        dead(bare, elf);
        assertTrue(tokens(bare).isEmpty());
        graveyard(1);
        GameState main = main();
        GameState rich = resolve(cast(main, t.one, rancid, land));
        dead(rich, land, elf);
        assertEquals(19, life(rich, t.one));
        assertEquals(19, life(rich, t.two));
        assertEquals(List.of("Spirit 1/1", "Spirit 1/1"), tokenNames(resolve(cast(main, t.one, wrath, null))));
    }

    // Flashback, cycling and echo

    @Test
    void flashbackMakesTokensAgain() {
        for (var one : Map.of("Call of the Herd", "Elephant 3/3", "Roar of the Wurm", "Wurm 6/6", "Chatter of the Squirrel", "Squirrel 1/1").entrySet()) {
            UUID held = hand(t.one, one.getKey()), used = grave(one.getKey());
            assertEquals(List.of(one.getValue()), tokenNames(resolve(spell(held, null))));
            GameState again = resolve(flashback(used));
            assertEquals(List.of(one.getValue()), tokenNames(again));
            assertEquals(Zone.EXILE, zone(again, used));
        }
    }

    @Test
    void volcanicSprayMissesFlyers() {
        UUID spray = grave("Volcanic Spray"), elf = theirs("Fyndhorn Elves"), faerie = theirs("Cloud of Faeries");
        GameState done = resolve(flashback(spray));
        dead(done, elf);
        on(done, faerie);
        assertEquals(19, life(done, t.one));
    }

    @Test
    void cyclingDrawsACard() {
        for (String name : List.of("Miscalculation", "Unearth", "Cloud of Faeries")) {
            UUID card = hand(t.one, name);
            GameState main = main();
            GameState done = resolve(sequencer.activateAbility(main, t.one, card, null, List.of(), 0).state());
            dead(done, card);
            assertEquals(hand(main, t.one), hand(done, t.one), name);
        }
    }

    @Test
    void echoCreatures() {
        UUID giant = theirs("Hill Giant"), knight = theirs("Black Knight");
        UUID shredder = hand(t.one, "Bone Shredder"), marshal = hand(t.one, "Goblin Marshal"), hermit = hand(t.one, "Deranged Hermit"), vindicate = hand(t.one, "Vindicate");
        GameState main = main();
        GameState shredded = run(cast(main, t.one, shredder, null), pick(giant));
        dead(shredded, giant);
        on(shredded, knight);
        GameState goblins = run(cast(main, t.one, marshal, null));
        assertEquals(2, tokens(goblins).size());
        assertEquals(4, tokens(run(cast(goblins, t.one, vindicate, marshal))).size());
        GameState nuts = run(cast(main, t.one, hermit, null));
        assertEquals(Collections.nCopies(4, "Squirrel 2/2"), tokenNames(nuts));
        assertSize(nuts, hermit, 1, 1);
        // Nothing is paid in the next upkeep.
        dead(nextTurn(nextTurn(nextTurn(nuts))), hermit);
    }

    // When something enters, dies or happens

    @Test
    void enteringCreatures() {
        UUID giant = theirs("Hill Giant"), orb = theirs("Winter Orb"), wall = hand(t.one, "Wall of Blossoms"), ape = hand(t.one, "Uktabi Orangutan"), jelly = hand(t.one, "Man-o'-War"), cloud = hand(t.one, "Cloud of Faeries");
        UUID island = mine("Island"), other = mine("Island");
        GameState main = main();
        assertEquals(hand(main, t.one), hand(run(cast(main, t.one, wall, null)), t.one), "The wall draws a card for itself");
        dead(run(cast(main, t.one, ape, null)), orb);
        held(run(cast(main, t.one, jelly, null), pick(giant)), giant);
        GameState tapped = main;
        for (UUID land : List.of(island, other)) tapped = Zones.withCard(tapped, tapped.cardInstances().get(land).withTapped(true));
        GameState free = run(cast(tapped, t.one, cloud, null), pick(island, other));
        assertFalse(free.cardInstances().get(island).tapped() || free.cardInstances().get(other).tapped());
    }

    @Test
    void dyingCreatures() {
        UUID festering = mine("Festering Goblin"), wurm = mine("Symbiotic Wurm"), rotlung = mine("Rotlung Reanimator"), cleric = mine("Doomed Necromancer");
        UUID elf = theirs("Fyndhorn Elves"), vindicate = hand(t.one, "Vindicate");
        GameState main = main();
        dead(run(cast(main, t.one, vindicate, festering), pick(elf)), elf);
        assertEquals(Collections.nCopies(7, "Insect 1/1"), tokenNames(run(cast(main, t.one, vindicate, wurm))));
        assertEquals(List.of("Zombie 2/2"), tokenNames(run(cast(main, t.one, vindicate, rotlung))));
        assertEquals(List.of("Zombie 2/2"), tokenNames(run(cast(main, t.one, vindicate, cleric))));
    }

    @Test
    void plagueSpitterSpitsInTheUpkeepAndWhenItDies() {
        UUID spitter = mine("Plague Spitter"), elf = theirs("Fyndhorn Elves"), giant = theirs("Hill Giant"), vindicate = hand(t.one, "Vindicate");
        GameState main = main();
        dead(main, elf);
        assertEquals(19, life(main, t.one));
        GameState spat = run(cast(main, t.one, vindicate, spitter));
        assertEquals(18, life(spat, t.two));
        on(spat, giant);
    }

    @Test
    void thingsThatWatch() {
        UUID giant = theirs("Hill Giant"), vindicate = hand(t.one, "Vindicate"), moon = hand(t.one, "Bad Moon"), land = hand(t.one, "Mountain"), disenchant = hand(t.one, "Disenchant");
        GameState plain = main();
        int before = hand(plain, t.one);
        mine("Dingus Staff");
        assertEquals(18, life(run(cast(main(), t.one, vindicate, giant)), t.two));
        mine("Enchantress's Presence");
        mine("Argothian Enchantress");
        assertEquals(before + 1, hand(run(cast(main(), t.one, moon, null)), t.one), "Two cards for one");
        UUID femeref = mine("Femeref Enchantress"), glorious = theirs("Glorious Anthem");
        GameState gone = run(cast(main(), t.one, disenchant, glorious));
        assertEquals(before, hand(gone, t.one));
        on(gone, femeref);
        mine("Horn of Greed");
        assertEquals(before, hand(run(sequencer.playLand(main(), t.one, land).state()), t.one));
    }

    @Test
    void everyUpkeep() {
        mine("Verdant Force");
        GameState start = upkeep();
        assertEquals(1, tokens(start).size());
        assertEquals(2, tokens(passUntil(nextTurn(start), GameStep.PRECOMBAT_MAIN)).size());
    }

    @Test
    void smokestackGrowsAndEats() {
        UUID stack = hand(t.one, "Smokestack"), land = mine("Mountain"), second = mine("Mountain"), swamp = theirs("Swamp"), forest = theirs("Forest");
        GameState state = resolve(spell(stack, null));
        state = Zones.withCard(state, state.cardInstances().get(stack).withCounters("soot", 1));
        GameState eaten = passUntil(nextTurn(state), GameStep.PRECOMBAT_MAIN);
        assertEquals(1, List.of(swamp, forest).stream().filter(id -> zone(eaten, id) == Zone.GRAVEYARD).count(), "The player whose upkeep it is gives up one");
        on(eaten, land, stack);
        GameState asked = nextTurn(eaten);
        while (asked.step() != GameStep.PRECOMBAT_MAIN) {
            var choice = sequencer.pendingChoice(asked).orElse(null);
            if (choice != null && choice.minimum() == 0 && choice.options().equals(List.of(stack))) asked = choose(asked, stack);
            else if (choice != null && choice.options().containsAll(List.of(stack, land, second))) asked = choice.minimum() == 1 ? choose(asked, land) : choose(asked, land, second);
            else asked = onwards(asked);
        }
        assertEquals(2, asked.cardInstances().get(stack).counters("soot"));
    }

    @Test
    void sacredMesaNeedsAPegasus() {
        UUID mesa = mine("Sacred Mesa"), second = hand(t.one, "Sacred Mesa");
        GameState main = main();
        dead(main, mesa);
        GameState made = run(act(resolve(cast(main, t.one, second, null)), second, "create"));
        assertEquals(List.of("Pegasus 1/1"), tokenNames(made));
        assertTrue(has(made, tokens(made).getFirst(), "flying"));
    }

    // Combat and size

    @Test
    void keywords() {
        UUID akroma = mine("Akroma, Angel of Wrath"), night = mine("Spirit of the Night"), knight = mine("Silver Knight"), boa = mine("River Boa"), marshal = mine("Skirk Fire Marshal");
        GameState main = main();
        for (String word : List.of("flying", "first_strike", "vigilance", "trample", "haste", "protection_B", "protection_R")) assertTrue(has(main, akroma, word), word);
        for (String word : List.of("flying", "trample", "haste", "protection_B")) assertTrue(has(main, night, word), word);
        assertFalse(has(main, night, "first_strike"));
        assertTrue(has(main, knight, "first_strike") && has(main, knight, "protection_R") && has(main, boa, "landwalk_island") && has(main, marshal, "protection_R"));
        GameState state = main;
        while (state.step() != GameStep.DECLARE_ATTACKERS) state = onwards(state);
        assertTrue(has(sequencer.choose(state, t.one, pick(night)).state(), night, "first_strike"));
    }

    @Test
    void sizes() {
        UUID anthem = mine("Glorious Anthem"), bears = mine("Grizzly Bears"), enemy = theirs("Grizzly Bears"), reckless = mine("Reckless One");
        theirs("Mogg Fanatic");
        GameState main = main();
        on(main, anthem);
        assertSize(main, bears, 3, 3);
        assertSize(main, enemy, 2, 2);
        assertSize(main, reckless, 3, 3);
        assertTrue(has(main, reckless, "haste"));
    }

    @Test
    void aurasOnCreatures() {
        UUID bears = mine("Grizzly Bears"), rancor = hand(t.one, "Rancor"), cloak = hand(t.one, "Armadillo Cloak"), disenchant = hand(t.one, "Disenchant");
        GameState main = main();
        GameState wild = resolve(cast(main, t.one, rancor, bears));
        assertSize(wild, bears, 4, 2);
        assertTrue(has(wild, bears, "trample"));
        held(resolve(cast(wild, t.one, disenchant, rancor)), rancor);
        GameState cloaked = resolve(cast(main, t.one, cloak, bears));
        assertSize(cloaked, bears, 4, 4);
        GameState hit = nextTurn(attackFrom(cloaked, bears));
        assertEquals(16, life(hit, t.two));
        assertEquals(24, life(hit, t.one));
    }

    @Test
    void aurasThatTakeCreatures() {
        UUID giant = theirs("Hill Giant"), treachery = hand(t.one, "Treachery"), abduction = hand(t.one, "Abduction"), vindicate = hand(t.one, "Vindicate"), island = mine("Island");
        GameState main = main();
        GameState tapped = Zones.withCard(Zones.withCard(main, main.cardInstances().get(island).withTapped(true)), main.cardInstances().get(giant).withTapped(true));
        GameState taken = run(cast(tapped, t.one, treachery, giant), pick(island));
        assertEquals(t.one, sequencer.project(taken).characteristics(giant).controllerId());
        assertFalse(taken.cardInstances().get(island).tapped());
        GameState abducted = run(cast(tapped, t.one, abduction, giant));
        assertEquals(t.one, sequencer.project(abducted).characteristics(giant).controllerId());
        assertFalse(abducted.cardInstances().get(giant).tapped());
        GameState home = run(cast(abducted, t.one, vindicate, giant));
        on(home, giant);
        assertEquals(t.two, sequencer.project(home).characteristics(giant).controllerId());
    }

    @Test
    void squirrelNestGivesTheLandAnAbility() {
        UUID forest = mine("Forest"), nest = hand(t.one, "Squirrel Nest");
        GameState grown = resolve(spell(nest, forest));
        String key = sequencer.project(grown).characteristics(forest).abilities().stream().filter(one -> one.startsWith("activated:")).findFirst().orElseThrow();
        assertEquals(List.of("Squirrel 1/1"), tokenNames(resolve(sequencer.activateAbility(grown, t.one, forest, key, List.of(), 0).state())));
    }

    @Test
    void landsThatBecomeCreatures() {
        UUID conclave = mine("Faerie Conclave"), village = mine("Treetop Village"), stones = mine("Stalking Stones"), burrows = mine("Goblin Burrows"), goblin = mine("Mogg Fanatic");
        GameState main = main();
        GameState faerie = run(act(main, conclave, "Faerie"));
        assertSize(faerie, conclave, 2, 1);
        DerivedCharacteristics c = sequencer.project(faerie).characteristics(conclave);
        assertTrue(c.isLand() && c.isCreature() && c.colors().equals(Set.of("U")) && c.abilities().contains("flying"));
        assertFalse(sequencer.project(nextTurn(faerie)).characteristics(conclave).isCreature());
        GameState ape = run(act(main, village, "Ape"));
        assertSize(ape, village, 3, 3);
        assertTrue(has(ape, village, "trample"));
        GameState golem = nextTurn(run(act(main, stones, "Elemental")));
        assertSize(golem, stones, 3, 3);
        assertTrue(sequencer.project(golem).characteristics(stones).cardTypes().containsAll(Set.of("Artifact", "Creature", "Land")));
        assertSize(run(act(main, burrows, "+2/+0", goblin)), goblin, 3, 1);
    }

    @Test
    void karnWakesArtifactsAndShrinks() {
        UUID karn = theirs("Karn, Silver Golem"), giant = mine("Hill Giant"), orb = theirs("Winter Orb");
        GameState main = main();
        GameState awake = run(act(pass(main), karn, "type+Creature", orb));
        assertSize(awake, orb, 2, 2);
        assertSize(resolve(blocks(attackFrom(main, giant), Map.of(karn, giant))), karn, 0, 8);
    }

    @Test
    void spiritmongerGrowsAndChangesColor() {
        UUID monger = mine("Spiritmonger"), giant = theirs("Hill Giant");
        GameState main = main();
        GameState blue = run(act(main, monger, "color="), pick(option("blue")));
        assertEquals(Set.of("U"), sequencer.project(blue).characteristics(monger).colors());
        GameState fought = passUntil(blocks(attackFrom(main, monger), Map.of(giant, monger)), GameStep.POSTCOMBAT_MAIN);
        assertSize(fought, monger, 7, 7);
        assertSize(passUntil(blocks(attackFrom(main, monger), Map.of()), GameStep.POSTCOMBAT_MAIN), monger, 6, 6);
        assertDoesNotThrow(() -> run(act(main, monger, "regenerate")));
    }

    @Test
    void ophidianDrawsInsteadOfBiting() {
        UUID snake = mine("Ophidian");
        GameState asked = resolve(blocksNothing(attack(snake)));
        int before = hand(asked, t.one);
        GameState drew = passUntil(run(asked, pick(snake)), GameStep.POSTCOMBAT_MAIN);
        assertEquals(before + 1, hand(drew, t.one));
        assertEquals(20, life(drew, t.two));
        assertEquals(19, life(passUntil(run(asked, List.of()), GameStep.POSTCOMBAT_MAIN), t.two));
    }

    private GameState blocksNothing(GameState state) { return state.step() == GameStep.DECLARE_BLOCKERS && !state.priority().isOpen() ? blocks(state, Map.of()) : state; }

    // Creatures with abilities

    @Test
    void creaturesThatShoot() {
        UUID giant = theirs("Hill Giant"), knight = theirs("Black Knight");
        for (String name : List.of("Razorfin Hunter", "Zuran Spellcaster", "Thornwind Faeries")) {
            UUID pinger = mine(name);
            assertEquals(19, life(resolve(act(main(), pinger, "damage", t.two.value())), t.two), name);
        }
        UUID smith = mine("Sparksmith"), hero = mine("Intrepid Hero"), wurm = theirs("Symbiotic Wurm");
        mine("Mogg Fanatic");
        theirs("Mogg Fanatic");
        GameState main = main();
        GameState shot = resolve(act(main, smith, "damage", giant));
        dead(shot, giant);
        assertEquals(16, life(shot, t.one), "Four Goblins, because the Hunter is one too");
        dead(run(act(main, hero, "destroy", wurm)), wurm);
        assertThrows(GameRuleViolation.class, () -> act(main, hero, "destroy", knight));
    }

    @Test
    void skirkFireMarshalNeedsFiveGoblins() {
        UUID marshal = mine("Skirk Fire Marshal"), giant = theirs("Hill Giant");
        for (int i = 0; i < 3; i++) mine("Mogg Fanatic");
        GameState four = main();
        assertThrows(GameRuleViolation.class, () -> act(four, marshal, "tap("));
        mine("Mogg Fanatic");
        GameState done = resolve(act(main(), marshal, "tap("));
        dead(done, giant);
        on(done, marshal);
        assertEquals(10, life(done, t.one));
        assertEquals(10, life(done, t.two));
    }

    @Test
    void motherOfRunesProtects() {
        UUID mother = mine("Mother of Runes"), bears = mine("Grizzly Bears"), enemy = theirs("Hill Giant");
        GameState main = main();
        assertTrue(has(run(act(main, mother, "protection", bears), pick(option("red"))), bears, "protection_R"));
        assertThrows(GameRuleViolation.class, () -> act(main, mother, "protection", enemy));
    }

    @Test
    void voltaicKeyAndBearscape() {
        UUID key = mine("Voltaic Key"), ring = mine("Sol Ring"), scape = mine("Bearscape"), a = grave("Mountain"), b = grave("Forest");
        GameState main = main();
        GameState tapped = Zones.withCard(main, main.cardInstances().get(ring).withTapped(true));
        assertFalse(resolve(act(tapped, key, "untap", ring)).cardInstances().get(ring).tapped());
        GameState bear = run(act(main, scape, "create"));
        assertEquals(List.of("Bear 2/2"), tokenNames(bear));
        assertEquals(List.of(Zone.EXILE, Zone.EXILE), List.of(zone(bear, a), zone(bear, b)));
    }
}
