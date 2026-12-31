package org.osswe.mtg.engine;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.engine.RulesSequencer.ChoiceKind;
import org.osswe.mtg.engine.RulesSequencer.PendingChoice;
import org.osswe.mtg.engine.SpellEngine.CastRequest;
import org.osswe.mtg.game.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The last cards, which each needed a part of the engine for themselves. */
class SpecialCardsRulesTest extends CardRulesTest {
    // Copy Artifact on a land that is an artifact for a while

    /** The copy is still an enchantment when the turn is over, and an original Mishra's Factory is then only a land. */
    @Test
    void aCopiedFactoryDiesToADiskThatTheFactoryItselfSurvives() {
        UUID factory = mine("Mishra's Factory"), copy = hand(t.one, "Copy Artifact"), disk = mine("Nevinyrral's Disk");
        GameState state = resolve(useKey(main(), t.one, factory, "become_creature", null));
        assertTrue(sequencer.project(state).characteristics(factory).cardTypes().contains("Artifact"));
        state = choose(resolve(cast(state, t.one, copy, null)), factory);
        assertEquals("Mishra's Factory", sequencer.project(state).characteristics(copy).name());
        assertEquals(Set.of("Enchantment", "Land"), sequencer.project(state).characteristics(copy).cardTypes());
        // The opponent is the active player and gets priority first.
        state = pass(passUntil(nextTurn(state), GameStep.PRECOMBAT_MAIN));
        state = resolve(use(state, t.one, disk, null));
        assertEquals(Zone.GRAVEYARD, zone(state, copy));
        assertEquals(Zone.GRAVEYARD, zone(state, disk));
        assertEquals(Zone.BATTLEFIELD, zone(state, factory));
        assertEquals("Copy Artifact", Effects.definition(state, copy).name());
    }

    /** The copy is a colorless enchantment land. Disenchant reaches it at any time, Divine Offering only while it is an artifact. */
    @Test
    void aCopiedFactoryIsAnEnchantmentAllTheTimeAndAnArtifactOnlyWhileItIsActivated() {
        UUID factory = mine("Mishra's Factory"), copy = hand(t.one, "Copy Artifact");
        UUID disenchant = hand(t.two, "Disenchant"), offering = hand(t.two, "Divine Offering"), tranquility = hand(t.one, "Tranquility");
        GameState state = resolve(useKey(main(), t.one, factory, "become_creature", null));
        GameState idle = choose(resolve(cast(state, t.one, copy, null)), factory), asked = pass(idle);
        assertEquals(Set.of(), sequencer.project(idle).characteristics(copy).colors());
        assertThrows(GameRuleViolation.class, () -> cast(asked, t.two, offering, copy));
        GameState gone = resolve(cast(asked, t.two, disenchant, copy));
        assertEquals(Zone.GRAVEYARD, zone(gone, copy));
        assertEquals(Zone.BATTLEFIELD, zone(gone, factory));
        GameState swept = resolve(cast(idle, t.one, tranquility, null));
        assertEquals(Zone.GRAVEYARD, zone(swept, copy));
        assertEquals(Zone.BATTLEFIELD, zone(swept, factory));
        GameState active = pass(resolve(useKey(idle, t.one, copy, "become_creature", null)));
        assertEquals(Set.of("Enchantment", "Land", "Artifact", "Creature"), sequencer.project(active).characteristics(copy).cardTypes());
        int life = active.players().get(t.two).lifeTotal();
        GameState offered = resolve(cast(active, t.two, offering, copy));
        assertEquals(Zone.GRAVEYARD, zone(offered, copy));
        assertEquals(life, offered.players().get(t.two).lifeTotal());
    }

    /** With the Factory activated in response, the Disk destroys both. */
    @Test
    void anActivatedFactoryDiesToADiskToo() {
        UUID factory = mine("Mishra's Factory"), disk = mine("Nevinyrral's Disk");
        GameState state = use(main(), t.one, disk, null);
        state = resolve(useKey(state, t.one, factory, "become_creature", null));
        assertEquals(Zone.GRAVEYARD, zone(state, factory));
    }

    // Magical Hack and Sleight of Mind

    private GameState change(GameState state, String spell, UUID target, String option) {
        GameState asked = resolveTop(cast(state, t.one, add(t.one, spell), target));
        return choose(asked, option(asked, option));
    }

    /** The spells are put in the hand before the game is set up, because a state cannot get new cards afterwards. */
    private final Map<String, Deque<UUID>> ready = new HashMap<>();

    private void prepare(String... spells) { for (String spell : spells) ready.computeIfAbsent(spell, key -> new ArrayDeque<>()).add(hand(t.one, spell)); }

    private UUID add(PlayerId player, String spell) { return ready.get(spell).remove(); }

    @Test
    void magicalHackChangesLandwalkAndItLasts() {
        prepare("Magical Hack");
        UUID wraith = mine("Bog Wraith");
        GameState state = change(main(), "Magical Hack", wraith, "Swamp → Island");
        assertTrue(has(state, wraith, "landwalk_island"));
        assertFalse(has(state, wraith, "landwalk_swamp"));
        assertTrue(Effects.definition(state, wraith).oracleText().startsWith("Islandwalk"));
        assertTrue(has(nextTurn(nextTurn(state)), wraith, "landwalk_island"));
    }

    @Test
    void onlyWordsInTheTextCanBeChosen() {
        prepare("Magical Hack", "Sleight of Mind");
        UUID wraith = mine("Bog Wraith");
        GameState asked = resolveTop(cast(main(), t.one, add(t.one, "Magical Hack"), wraith));
        assertEquals(Set.of("Swamp → Plains", "Swamp → Island", "Swamp → Mountain", "Swamp → Forest"), Set.copyOf(sequencer.pendingChoice(asked).orElseThrow().labels().values()));
        // Without a color word there is nothing to ask.
        GameState state = resolveTop(cast(choose(asked, option(asked, "Swamp → Plains")), t.one, add(t.one, "Sleight of Mind"), wraith));
        assertTrue(sequencer.pendingChoice(state).isEmpty());
        assertTrue(state.stack().isEmpty());
        assertTrue(has(state, wraith, "landwalk_plains"));
    }

    @Test
    void aHackedBasicLandMakesOtherManaButKeepsItsName() {
        prepare("Magical Hack");
        UUID mountain = mine("Mountain");
        GameState state = change(main(), "Magical Hack", mountain, "Mountain → Swamp");
        assertEquals(List.of("B"), sequencer.manaAbilities(state, mountain).stream().map(ManaAbility::mana).toList());
        assertEquals("Mountain", sequencer.project(state).characteristics(mountain).name());
        assertEquals("({T}: Add {B}.)", Effects.definition(state, mountain).oracleText());
    }

    @Test
    void sleightOfMindChangesProtection() {
        prepare("Sleight of Mind");
        UUID knight = theirs("White Knight"), bolt = hand(t.one, "Lightning Bolt"), terror = hand(t.one, "Terror");
        GameState state = change(main(), "Sleight of Mind", knight, "black → red");
        assertThrows(GameRuleViolation.class, () -> cast(state, t.one, bolt, knight));
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(state, t.one, terror, knight)), knight));
    }

    @Test
    void aSpellWhoseTargetNoLongerFitsDoesNotResolve() {
        prepare("Sleight of Mind");
        UUID elemental = mine("Air Elemental"), terror = hand(t.two, "Terror");
        GameState state = pass(main());
        state = cast(state, t.two, terror, elemental);
        state = pass(state);
        state = change(state, "Sleight of Mind", state.stack().getFirst().objectId(), "black → blue");
        state = resolve(state);
        assertEquals(Zone.BATTLEFIELD, zone(state, elemental));
        assertEquals(Zone.GRAVEYARD, zone(state, terror));
        // In the graveyard it is the printed card again.
        assertEquals(CATALOG.find("Terror").orElseThrow(), Effects.definition(state, terror));
    }

    @Test
    void theChosenEffectOfASpellIsChangedToo() {
        prepare("Sleight of Mind");
        UUID blast = hand(t.two, "Red Elemental Blast"), elemental = mine("Air Elemental");
        GameState state = rich(pass(main()));
        String destroy = SpellAbility.keys(CATALOG.find("Red Elemental Blast").orElseThrow().abilities()).stream().filter(key -> key.contains("destroy")).findFirst().orElseThrow();
        state = sequencer.castSpell(state, t.two, new CastRequest(blast, elemental, 0, ManaPool.of("R"), List.of(), destroy)).state();
        state = change(pass(state), "Sleight of Mind", state.stack().getFirst().objectId(), "blue → green");
        assertEquals("spell:counter_or_destroy::spell green|permanent green", state.stack().getFirst().abilityKey());
        assertEquals(Zone.BATTLEFIELD, zone(resolve(state), elemental));
    }

    @Test
    void aChangedSpellBecomesAPermanentWithTheChangedText() {
        prepare("Sleight of Mind");
        UUID knight = hand(t.one, "Black Knight");
        GameState state = cast(main(), t.one, knight, null);
        state = resolve(change(state, "Sleight of Mind", state.stack().getFirst().objectId(), "white → green"));
        assertEquals(Zone.BATTLEFIELD, zone(state, knight));
        assertTrue(has(state, knight, "protection_G"));
        assertFalse(has(state, knight, "protection_W"));
    }

    @Test
    void aCopyDoesNotGetTheChangedText() {
        prepare("Sleight of Mind");
        UUID knight = mine("White Knight"), clone = hand(t.one, "Clone");
        GameState state = change(main(), "Sleight of Mind", knight, "black → red");
        state = choose(resolve(cast(state, t.one, clone, null)), knight);
        assertTrue(has(state, clone, "protection_B"));
        assertFalse(has(state, clone, "protection_R"));
    }

    @Test
    void aChangedPermanentThatBecomesACopyHasTheWordsChangedThere() {
        prepare("Sleight of Mind");
        UUID white = mine("White Knight"), beasts = mine("Whirling Dervish"), doppelganger = hand(t.one, "Vesuvan Doppelganger");
        GameState state = choose(resolve(cast(main(), t.one, doppelganger, null)), white);
        state = change(state, "Sleight of Mind", doppelganger, "black → red");
        assertTrue(has(state, doppelganger, "protection_R"));
        state = PausedEffects.copy(state, doppelganger, beasts, false);
        assertEquals("Whirling Dervish", sequencer.project(state).characteristics(doppelganger).name());
        assertTrue(has(state, doppelganger, "protection_R"));
        assertFalse(has(state, doppelganger, "protection_B"));
    }

    @Test
    void theTextIsAsPrintedAfterLeavingTheBattlefield() {
        prepare("Magical Hack", "Unsummon");
        UUID wraith = mine("Bog Wraith");
        GameState state = change(main(), "Magical Hack", wraith, "Swamp → Island");
        state = resolve(cast(state, t.one, add(t.one, "Unsummon"), wraith));
        assertEquals(CATALOG.find("Bog Wraith").orElseThrow(), Effects.definition(state, wraith));
        assertTrue(state.cardInstances().get(wraith).counters().isEmpty());
    }

    @Test
    void severalChangesApplyInOrder() {
        prepare("Magical Hack", "Magical Hack");
        UUID wraith = mine("Bog Wraith");
        GameState state = change(change(main(), "Magical Hack", wraith, "Swamp → Island"), "Magical Hack", wraith, "Island → Forest");
        assertTrue(has(state, wraith, "landwalk_forest"));
        assertFalse(has(state, wraith, "landwalk_island"));
    }

    @Test
    void theColorOfATokenIsInTheTextOfItsMaker() {
        prepare("Sleight of Mind");
        UUID boris = mine("Boris Devilboon");
        GameState state = change(main(), "Sleight of Mind", boris, "black → green");
        state = resolve(use(state, t.one, boris, null));
        DerivedCharacteristics demon = sequencer.project(state).characteristics(tokens(state).getFirst());
        assertEquals("Minor Demon", demon.name());
        assertEquals(Set.of("G", "R"), demon.colors());
    }

    @Test
    void aForkMakesABlueCopyWhenItsTextSaysSo() {
        prepare("Sleight of Mind");
        UUID bolt = hand(t.one, "Lightning Bolt"), fork = hand(t.one, "Fork");
        GameState state = cast(main(), t.one, bolt, t.two.value());
        state = cast(state, t.one, fork, state.stack().getFirst().objectId());
        state = change(state, "Sleight of Mind", state.stack().getLast().objectId(), "red → blue");
        while (state.stack().size() < 3 && state.stack().stream().noneMatch(object -> object.kind() == StackObjectKind.SPELL_COPY)) state = pass(state);
        StackObject copy = state.stack().stream().filter(object -> object.kind() == StackObjectKind.SPELL_COPY).findFirst().orElseThrow();
        assertEquals(Set.of("U"), Effects.definition(state, copy.sourceCardInstanceId()).colors());
    }

    @Test
    void sunglassesOfUrzaCanMakeOtherManaCount() {
        prepare("Sleight of Mind");
        UUID glasses = mine("Sunglasses of Urza"), terror = hand(t.one, "Terror"), bears = theirs("Grizzly Bears");
        GameState state = change(main(), "Sleight of Mind", glasses, "red → black");
        state = pools(state, ManaPool.of("WW"), t.one);
        assertEquals(ManaPool.of("WW"), sequencer.suggestPayment(state, t.one, terror, null, 1, 0).orElseThrow());
        state = sequencer.castSpell(state, t.one, new CastRequest(terror, bears, 0, ManaPool.of("WW"))).state();
        assertEquals(Zone.GRAVEYARD, zone(resolve(state), bears));
    }

    @Test
    void martyrsCryCanBeAboutAnotherColor() {
        prepare("Sleight of Mind");
        UUID cry = hand(t.one, "Martyr's Cry"), lions = mine("Savannah Lions"), bears = theirs("Grizzly Bears");
        GameState state = cast(main(), t.one, cry, null);
        state = resolve(change(state, "Sleight of Mind", state.stack().getFirst().objectId(), "white → green"));
        assertEquals(Zone.EXILE, zone(state, bears));
        assertEquals(Zone.BATTLEFIELD, zone(state, lions));
    }

    /** The engine must read every color and basic land type from the ability keys, or a changed text would not change what happens. */
    @Test
    void everyWordThatCanBeChangedChangesWhatTheCardDoes() {
        int checked = 0;
        for (CardDefinition card : CATALOG.all()) {
            if (card.abilities().contains("only_for_ante")) continue;
            for (List<String> words : List.of(TextChange.COLORS, TextChange.LANDS)) {
                for (String from : words) {
                    if (!TextChange.contains(card, from)) continue;
                    for (String to : words) {
                        if (to.equals(from)) continue;
                        CardDefinition changed = TextChange.changed(card, from, to);
                        String what = card.name() + ", " + from + " to " + to + ": " + changed.oracleText() + " " + changed.abilities();
                        assertFalse(TextChange.contains(changed, from), what);
                        assertTrue(TextChange.contains(changed, to), what);
                        assertTrue(!changed.abilities().equals(card.abilities()) || !changed.typeLine().equals(card.typeLine()), what);
                        for (String key : changed.abilities()) assertTrue(CardCatalogTest.isKnown(key), what);
                        assertEquals(card.name(), changed.name());
                        checked++;
                    }
                }
            }
        }
        assertTrue(checked > 400, "Only " + checked);
    }

    // Illusionary Mask

    /** Activates the Mask with exactly this mana; the choice of a creature card is then waiting, if there is any. */
    private GameState mask(GameState state, UUID mask, String mana) {
        GameState paid = pools(state, ManaPool.of(mana), t.one);
        String key = sequencer.project(paid).characteristics(mask).abilities().iterator().next();
        return resolveTop(sequencer.activateAbility(paid, t.one, mask, key, List.of(), mana.length()).state());
    }

    /** The face-down creature, which has got a new id. */
    private static UUID masked(GameState state) { return state.cardInstances().values().stream().filter(CardInstance::isFaceDown).map(CardInstance::instanceId).findFirst().orElseThrow(); }

    private GameState faceDown(GameState state, UUID mask, String mana, UUID creature) { return resolve(choose(mask(state, mask, mana), creature)); }

    @Test
    void theManaSpentDecidesWhichCreaturesCanBeMasked() {
        UUID mask = mine("Illusionary Mask"), djinn = hand(t.one, "Mahamoti Djinn"), merfolk = hand(t.one, "Merfolk of the Pearl Trident"),
                bears = hand(t.one, "Grizzly Bears"), lord = hand(t.one, "Lord of Atlantis"), thopter = hand(t.one, "Ornithopter"), bolt = hand(t.one, "Lightning Bolt");
        GameState main = main();
        assertEquals(Set.of(merfolk, lord, thopter), Set.copyOf(sequencer.pendingChoice(mask(main, mask, "UU")).orElseThrow().options()));
        assertEquals(Set.of(thopter, bears), Set.copyOf(sequencer.pendingChoice(mask(main, mask, "GG")).orElseThrow().options()));
        assertEquals(List.of(thopter), sequencer.pendingChoice(mask(main, mask, "")).orElseThrow().options());
        assertTrue(sequencer.pendingChoice(mask(main, mask, "UUUUUU")).orElseThrow().options().contains(djinn));
        assertFalse(sequencer.pendingChoice(mask(main, mask, "UUUUUU")).orElseThrow().options().contains(bolt));
    }

    /** With more mana in the pool than X, the mana that fits the hand is spent. */
    @Test
    void theMaskIsPaidWithTheManaThatFitsTheCreatures() {
        UUID mask = mine("Illusionary Mask"), knight = hand(t.one, "White Knight");
        GameState paid = pools(main(), ManaPool.of("WWGGGG"), t.one);
        String key = sequencer.project(paid).characteristics(mask).abilities().iterator().next();
        GameState used = sequencer.activateAbility(paid, t.one, mask, key, List.of(), 2).state();
        assertEquals(ManaPool.of("GGGG"), used.players().get(t.one).manaPool());
        assertEquals(List.of(knight), sequencer.pendingChoice(resolveTop(used)).orElseThrow().options());
    }

    /** Trying every way to pay this would take minutes. */
    @Test
    void veryMuchManaIsNoProblemForTheMask() {
        UUID mask = mine("Illusionary Mask"), djinn = hand(t.one, "Mahamoti Djinn"), knight = hand(t.one, "White Knight"), fireball = hand(t.one, "Fireball");
        GameState rich = pools(main(), new ManaPool(900, 900, 900, 900, 900, 900), t.one);
        String key = sequencer.project(rich).characteristics(mask).abilities().iterator().next();
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> {
            List<LegalChoices.LegalAction> actions = new LegalChoices(sequencer).actions(rich, t.one);
            assertTrue(actions.stream().filter(action -> action.cardId().equals(fireball)).anyMatch(action -> action.maximumX() == null || action.maximumX() >= 900));
            GameState used = sequencer.activateAbility(rich, t.one, mask, key, List.of(), 1000).state();
            assertEquals(4400, used.players().get(t.one).manaPool().total());
            assertEquals(Set.of(djinn, knight), Set.copyOf(sequencer.pendingChoice(resolveTop(used)).orElseThrow().options()));
        });
    }

    @Test
    void aMaskedCreatureIsAnOrdinaryTwoTwoThatCanBeAnswered() {
        UUID mask = mine("Illusionary Mask"), djinn = hand(t.one, "Mahamoti Djinn"), counterspell = hand(t.two, "Counterspell");
        GameState cast = choose(mask(main(), mask, "UUUUUU"), djinn);
        assertFalse(cast.cardInstances().containsKey(djinn), "The opponent may know the old id");
        djinn = masked(cast);
        assertEquals(1, cast.stack().size());
        assertEquals("Face-down creature", Effects.definition(cast, djinn).name());
        GameState countered = resolve(cast(pass(cast), t.two, counterspell, cast.stack().getFirst().objectId()));
        assertEquals(Zone.GRAVEYARD, zone(countered, djinn));
        assertEquals("Mahamoti Djinn", Effects.definition(countered, djinn).name());
        GameState state = resolve(cast);
        assertSize(state, djinn, 2, 2);
        DerivedCharacteristics seen = sequencer.project(state).characteristics(djinn);
        assertEquals(Set.of(), seen.colors());
        assertEquals(Set.of(), seen.abilities());
        assertEquals(0, seen.manaCost().manaValue());
    }

    @Test
    void attackingTurnsAMaskedCreatureUp() {
        UUID mask = mine("Illusionary Mask"), djinn = hand(t.one, "Mahamoti Djinn");
        GameState state = faceDown(main(), mask, "UUUUUU", djinn);
        djinn = masked(state);
        state = nextTurn(nextTurn(state));
        assertTrue(state.cardInstances().get(djinn).isFaceDown());
        state = attackFrom(state, djinn);
        assertFalse(state.cardInstances().get(djinn).isFaceDown());
        assertSize(state, djinn, 5, 6);
        assertTrue(has(state, djinn, "flying"));
    }

    @Test
    void damageTurnsAMaskedCreatureUpBeforeItIsDealt() {
        UUID mask = mine("Illusionary Mask"), djinn = hand(t.one, "Mahamoti Djinn"), bolt = hand(t.two, "Lightning Bolt");
        GameState state = faceDown(main(), mask, "UUUUUU", djinn);
        djinn = masked(state);
        state = resolve(cast(pass(state), t.two, bolt, djinn));
        assertEquals(Zone.BATTLEFIELD, zone(state, djinn));
        assertSize(state, djinn, 5, 6);
        assertEquals(3, state.cardInstances().get(djinn).markedDamage());
    }

    /** White Knight is turned up before the black spell deals its damage, and is then protected from it. */
    @Test
    void theRealCreaturesAbilitiesApplyToTheDamage() {
        UUID mask = mine("Illusionary Mask"), knight = hand(t.one, "White Knight"), pestilence = theirs("Pestilence");
        GameState state = faceDown(main(), mask, "WW", knight);
        knight = masked(state);
        state = resolve(useKey(pass(state), t.two, pestilence, "damage", null));
        assertFalse(state.cardInstances().get(knight).isFaceDown());
        assertEquals(0, state.cardInstances().get(knight).markedDamage());
    }

    @Test
    void aMaskedBlockerDealsItsRealDamage() {
        UUID mask = mine("Illusionary Mask"), golem = hand(t.one, "Craw Wurm"), giant = theirs("Hill Giant");
        GameState state = nextTurn(faceDown(main(), mask, "GGGGGG", golem));
        golem = masked(state);
        state = attackFrom(state, giant);
        state = blocks(state, Map.of(golem, giant));
        assertTrue(state.cardInstances().get(golem).isFaceDown());
        state = passUntil(state, GameStep.POSTCOMBAT_MAIN);
        assertEquals(Zone.GRAVEYARD, zone(state, giant));
        assertEquals(Zone.BATTLEFIELD, zone(state, golem));
        assertFalse(state.cardInstances().get(golem).isFaceDown());
    }

    @Test
    void tappingTurnsUpButEnteringTappedDoesNot() {
        UUID mask = mine("Illusionary Mask"), wurm = hand(t.one, "Craw Wurm"), icy = theirs("Icy Manipulator");
        GameState state = faceDown(main(), mask, "GGGGGG", wurm);
        wurm = masked(state);
        state = resolve(use(pass(state), t.two, icy, wurm));
        assertTrue(state.cardInstances().get(wurm).tapped());
        assertSize(state, wurm, 6, 4);
    }

    @Test
    void enteringTappedDoesNotTurnItUp() {
        UUID mask = mine("Illusionary Mask"), wurm = hand(t.one, "Craw Wurm");
        theirs("Kismet");
        GameState state = faceDown(main(), mask, "GGGGGG", wurm);
        wurm = masked(state);
        assertTrue(state.cardInstances().get(wurm).tapped());
        assertTrue(state.cardInstances().get(wurm).isFaceDown());
    }

    @Test
    void entersAndDiesAbilitiesOfTheHiddenCardDoNothing() {
        UUID mask = mine("Illusionary Mask"), egg = hand(t.one, "Rukh Egg"), wrath = hand(t.one, "Wrath of God");
        GameState state = faceDown(main(), mask, "RRRR", egg);
        egg = masked(state);
        state = nextTurn(resolve(cast(state, t.one, wrath, null)));
        assertEquals(Zone.GRAVEYARD, zone(state, egg));
        assertTrue(tokens(state).isEmpty());
        assertEquals("Rukh Egg", Effects.definition(state, egg).name());
    }

    @Test
    void aCopyOfAFaceDownCreatureIsJustATwoTwo() {
        UUID mask = mine("Illusionary Mask"), djinn = hand(t.one, "Mahamoti Djinn"), clone = hand(t.one, "Clone"), bolt = hand(t.one, "Lightning Bolt");
        GameState state = faceDown(main(), mask, "UUUUUU", djinn);
        djinn = masked(state);
        state = choose(resolve(cast(state, t.one, clone, null)), djinn);
        assertSize(state, clone, 2, 2);
        assertEquals(Zone.GRAVEYARD, zone(resolve(cast(state, t.one, bolt, clone)), clone));
    }

    @Test
    void theMaskWorksOnlyAsASorceryAndMayFindNothing() {
        UUID mask = mine("Illusionary Mask"), wurm = hand(t.one, "Craw Wurm");
        GameState state = main();
        String key = sequencer.project(state).characteristics(mask).abilities().iterator().next();
        assertTrue(sequencer.pendingChoice(mask(state, mask, "GG")).isEmpty());
        assertEquals(Zone.HAND, zone(answer(mask(state, mask, "GGGGGG"), 0), wurm));
        GameState later = pools(passUntil(state, GameStep.END_STEP), ManaPool.of("GGGGGG"), t.one);
        assertThrows(GameRuleViolation.class, () -> sequencer.activateAbility(later, t.one, mask, key, List.of(), 6));
    }

    // Word of Command

    private UUID wordOfCommand;

    /** Casts it at the opponent, whose hand is then being looked at. */
    private GameState command(GameState state) {
        GameState paid = pools(pools(state, ManaPool.empty(), null), ManaPool.of("BB"), t.one);
        return resolveTop(sequencer.castSpell(paid, t.one, new CastRequest(wordOfCommand, t.two.value(), 0, ManaPool.of("BB"))).state());
    }

    private GameState opponents(int lands, String land) {
        wordOfCommand = hand(t.one, "Word of Command");
        for (int i = 0; i < lands; i++) theirs(land);
        return main();
    }

    private long tapped(GameState state) { return state.players().get(t.two).battlefield().stream().filter(id -> state.cardInstances().get(id).tapped()).count(); }

    @Test
    void theOpponentCastsTheChosenSpellAtThemselves() {
        UUID bolt = hand(t.two, "Lightning Bolt"), bears = hand(t.two, "Grizzly Bears");
        GameState asked = command(opponents(3, "Mountain"));
        PendingChoice cards = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(t.one, cards.playerId());
        assertEquals(Set.of(bolt, bears), Set.copyOf(cards.options()));
        asked = choose(asked, bolt);
        assertEquals(t.one, sequencer.pendingChoice(asked).orElseThrow().playerId());
        GameState state = choose(asked, t.two.value());
        assertEquals(1, state.stack().size());
        assertEquals(t.two, state.stack().getFirst().controllerId());
        assertEquals(1, tapped(state));
        assertEquals(Zone.GRAVEYARD, zone(state, wordOfCommand));
        assertEquals(17, life(resolve(state), t.two));
    }

    @Test
    void aCardThatCannotBePaidForStaysInTheHand() {
        UUID bolt = hand(t.two, "Lightning Bolt");
        theirs("Mox Ruby");
        GameState state = choose(command(opponents(2, "Island")));
        assertTrue(state.stack().isEmpty());
        assertEquals(Zone.HAND, zone(state, bolt));
        assertEquals(0, tapped(state));
    }

    @Test
    void aLandIsOnlyPlayedInTheOpponentsOwnTurn() {
        UUID forest = hand(t.two, "Forest");
        GameState main = opponents(0, "Forest");
        assertEquals(Zone.HAND, zone(choose(command(main)), forest));
        GameState theirTurn = pass(passUntil(nextTurn(main), GameStep.PRECOMBAT_MAIN));
        assertEquals(t.one, theirTurn.priority().playerWithPriority().orElseThrow());
        GameState state = choose(command(theirTurn), forest);
        assertEquals(Zone.BATTLEFIELD, zone(state, forest));
        assertEquals(1, state.players().get(t.two).landPlaysThisTurn());
    }

    /** A creature can be cast although it is not the opponent's turn, and the opponent then controls it. */
    @Test
    void aCreatureIsCastForItsOwner() {
        UUID bears = hand(t.two, "Grizzly Bears");
        GameState state = resolve(choose(command(opponents(3, "Forest"))));
        assertEquals(Zone.BATTLEFIELD, zone(state, bears));
        assertEquals(t.two, sequencer.project(state).characteristics(bears).controllerId());
        assertEquals(2, tapped(state));
    }

    @Test
    void theCasterChoosesX() {
        UUID fireball = hand(t.two, "Fireball");
        hand(t.two, "Island");
        GameState asked = choose(command(opponents(4, "Mountain")), fireball);
        asked = choose(asked, t.two.value());
        assertEquals(4, sequencer.pendingChoice(asked).orElseThrow().options().size());
        GameState state = choose(asked, option(asked, "3"));
        assertEquals(3, state.stack().getFirst().chosenX());
        assertEquals(4, tapped(state));
        assertEquals(17, life(resolve(state), t.two));
    }

    @Test
    void theCasterChoosesTheEffectOfAChooseOneSpell() {
        UUID salve = hand(t.two, "Healing Salve");
        GameState asked = choose(command(opponents(1, "Plains")));
        PendingChoice effect = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(ChoiceKind.CHOOSE_OPTION, effect.kind());
        assertEquals(2, effect.options().size());
        UUID gains = effect.labels().entrySet().stream().filter(entry -> entry.getValue().contains("gains 3 life")).findFirst().orElseThrow().getKey();
        GameState state = resolve(choose(choose(asked, gains), t.one.value()));
        assertEquals(23, life(state, t.one));
        assertEquals(Zone.GRAVEYARD, zone(state, salve));
    }

    /** Demonic Tutor asks its controller, but the caster of Word of Command answers. */
    @Test
    void theCasterChoosesWhileTheSpellResolves() {
        UUID tutor = hand(t.two, "Demonic Tutor");
        t.library(t.two, 3);
        GameState cast = choose(command(opponents(2, "Swamp")));
        assertEquals(tutor, cast.stack().getFirst().cardInstanceId());
        GameState state = resolveTop(cast);
        PendingChoice search = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(ChoiceKind.SEARCH_LIBRARY, search.kind());
        assertEquals(t.one, search.playerId());
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(state, t.two, List.of(search.options().getFirst())));
        GameState found = sequencer.choose(state, t.one, List.of(search.options().getFirst())).state();
        assertEquals(Zone.HAND, zone(found, search.options().getFirst()));
    }

    /** The cost of Sacrifice asks for a creature while Word of Command is still resolving. */
    @Test
    void theCasterChoosesHowACostIsPaid() {
        UUID sacrifice = hand(t.two, "Sacrifice"), bears = theirs("Grizzly Bears"), giant = theirs("Hill Giant");
        GameState asked = choose(command(opponents(1, "Swamp")));
        PendingChoice cost = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(ChoiceKind.CHOOSE_COST, cost.kind());
        assertEquals(t.one, cost.playerId());
        assertEquals(Set.of(bears, giant), Set.copyOf(cost.options()));
        GameState state = choose(asked, giant);
        assertEquals(Zone.GRAVEYARD, zone(state, giant));
        assertEquals(Zone.GRAVEYARD, zone(state, wordOfCommand));
        assertEquals(List.of(sacrifice), state.stack().stream().map(StackObject::cardInstanceId).toList());
        assertEquals(4, resolve(state).players().get(t.two).manaPool().black());
    }

    /** Which lands are tapped can matter more than the spell. */
    @Test
    void theCasterChoosesWhichLandsAreTapped() {
        UUID bears = hand(t.two, "Grizzly Bears"), sea = theirs("Tropical Island"), island = theirs("Island");
        GameState start = command(opponents(3, "Forest"));
        GameState asked = choose(start);
        PendingChoice lands = sequencer.pendingChoice(asked).orElseThrow();
        assertEquals(t.one, lands.playerId());
        assertEquals(5, lands.options().size());
        assertEquals("Tap Tropical Island", lands.labels().get(sea));
        GameState state = choose(asked, sea, island);
        assertEquals(2, tapped(state));
        assertTrue(state.cardInstances().get(sea).tapped() && state.cardInstances().get(island).tapped());
        assertEquals(List.of(bears), state.stack().stream().map(StackObject::cardInstanceId).toList());
        // No more than the spell needs, and what is missing is found.
        assertEquals(2, lands.maximum());
        assertTrue(choose(asked, island).cardInstances().get(island).tapped());
        assertEquals(2, tapped(choose(asked, island)));
        assertEquals(2, tapped(choose(asked)));
    }

    @Test
    void theTargetsAreKeptWhileTheLandsAreChosen() {
        UUID bolt = hand(t.two, "Lightning Bolt"), city = theirs("Volcanic Island");
        GameState asked = choose(choose(command(opponents(2, "Mountain"))), t.two.value());
        assertEquals(Zone.HAND, zone(asked, bolt));
        GameState state = choose(asked, city);
        assertTrue(state.cardInstances().get(city).tapped());
        assertEquals(17, life(resolve(state), t.two));
    }

    @Test
    void theOpponentCanAnswerTheirOwnSpell() {
        UUID bolt = hand(t.two, "Lightning Bolt"), counterspell = hand(t.two, "Counterspell");
        GameState state = choose(choose(command(opponents(1, "Mountain")), bolt), t.two.value());
        state = resolve(cast(pass(state), t.two, counterspell, state.stack().getFirst().objectId()));
        assertEquals(20, life(state, t.two));
        assertEquals(Zone.GRAVEYARD, zone(state, bolt));
    }

    @Test
    void anEmptyHandHasNothingToCommand() {
        GameState state = command(opponents(1, "Mountain"));
        while (sequencer.pendingChoice(state).isPresent()) state = choose(state);
        assertTrue(state.stack().isEmpty());
    }

    // Shahrazad

    private void library(PlayerId player, int count, String card) { for (int i = 0; i < count; i++) t.card(player, Zone.LIBRARY, CATALOG.find(card).orElseThrow()); }

    /** Resolves Shahrazad; the opening hands of the subgame are then dealt. */
    private GameState subgame(UUID shahrazad) { return resolveTop(cast(main(), t.one, shahrazad, null)); }

    private GameState keepBoth(GameState state) {
        GameState next = state;
        while (sequencer.pendingChoice(next).filter(choice -> choice.kind() == ChoiceKind.KEEP_OR_MULLIGAN).isPresent()) next = choose(next, option(next, "Keep"));
        return next;
    }

    @Test
    void aSubgameIsPlayedWithTheLibraries() {
        UUID shahrazad = hand(t.one, "Shahrazad"), lions = mine("Savannah Lions"), bolt = hand(t.two, "Lightning Bolt");
        library(t.one, 12, "Plains");
        library(t.two, 15, "Island");
        GameState before = main();
        GameState dealt = resolveTop(cast(before, t.one, shahrazad, null));
        assertEquals(1, RulesSequencer.subgames(dealt));
        GameState game = keepBoth(dealt);
        assertEquals(1, game.turnNumber());
        assertEquals(GameStep.UPKEEP, game.step());
        for (PlayerId player : List.of(t.one, t.two)) {
            PlayerState inside = game.players().get(player);
            assertEquals(7, inside.hand().size());
            assertEquals(before.players().get(player).library().size() - 7, inside.library().size());
            assertEquals(20, inside.lifeTotal());
            assertTrue(inside.battlefield().isEmpty() && inside.graveyard().isEmpty());
        }
        EngineResult conceded = sequencer.concede(game, t.two);
        GameState after = conceded.state();
        assertEquals(0, RulesSequencer.subgames(after));
        assertTrue(after.revision() > game.revision());
        assertEquals(20, life(after, t.one));
        assertEquals(10, life(after, t.two));
        assertEquals(Zone.GRAVEYARD, zone(after, shahrazad));
        assertEquals(Zone.BATTLEFIELD, zone(after, lions));
        assertEquals(Zone.HAND, zone(after, bolt));
        for (PlayerId player : List.of(t.one, t.two)) {
            assertEquals(Set.copyOf(before.players().get(player).library()), Set.copyOf(after.players().get(player).library()));
        }
        assertTrue(conceded.events().stream().noneMatch(event -> event.type() == EngineEvent.EventType.PLAYER_LOST));
        assertEquals(t.one, after.priority().playerWithPriority().orElseThrow());
    }

    /** CR 729.3: with fewer than seven cards a player loses in the first upkeep. Half of an odd life total is rounded up. */
    @Test
    void aSmallLibraryLosesTheSubgameAtOnce() {
        UUID shahrazad = hand(t.one, "Shahrazad");
        library(t.two, 20, "Island");
        GameState start = main();
        for (UUID card : List.copyOf(start.players().get(t.one).library()).stream().skip(3).toList()) start = Zones.move(start, card, Zone.GRAVEYARD, null, start.stack());
        start = Zones.withPlayer(start, start.players().get(t.one).withLifeTotal(15));
        GameState after = keepBoth(resolveTop(cast(start, t.one, shahrazad, null)));
        assertEquals(0, RulesSequencer.subgames(after));
        assertEquals(7, life(after, t.one));
        assertEquals(20, life(after, t.two));
    }

    /** Nobody wins a drawn subgame, so both players lose half their life. */
    @Test
    void aDrawnSubgameHurtsBothPlayers() {
        UUID shahrazad = hand(t.one, "Shahrazad");
        GameState start = main();
        for (PlayerId player : List.of(t.one, t.two)) {
            for (UUID card : List.copyOf(start.players().get(player).library())) start = Zones.move(start, card, Zone.GRAVEYARD, null, start.stack());
        }
        GameState after = keepBoth(resolveTop(cast(start, t.one, shahrazad, null)));
        assertEquals(10, life(after, t.one));
        assertEquals(10, life(after, t.two));
    }

    @Test
    void aMulliganInASubgamePutsACardOnTheBottom() {
        UUID shahrazad = hand(t.one, "Shahrazad");
        library(t.one, 10, "Plains");
        library(t.two, 10, "Island");
        GameState state = subgame(shahrazad);
        PlayerId first = sequencer.pendingChoice(state).orElseThrow().playerId();
        state = choose(state, option(state, "Mulligan"));
        state = choose(state, option(state, "Keep"));
        assertEquals(first, sequencer.pendingChoice(state).orElseThrow().playerId());
        state = choose(state, option(state, "Keep"));
        PendingChoice bottom = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(ChoiceKind.PUT_ON_BOTTOM, bottom.kind());
        assertEquals(first, bottom.playerId());
        assertEquals(7, bottom.options().size());
        UUID card = bottom.options().getFirst();
        state = choose(state, card);
        assertEquals(6, state.players().get(first).hand().size());
        assertEquals(card, state.players().get(first).library().getLast());
    }

    /** CR 729.6: a subgame can have a subgame of its own. */
    @Test
    void aShahrazadInASubgameStartsAnotherOne() {
        UUID shahrazad = hand(t.one, "Shahrazad");
        library(t.one, 30, "Shahrazad");
        library(t.two, 30, "Island");
        GameState state = keepBoth(subgame(shahrazad));
        while (!state.activePlayerId().equals(t.one) || state.step() != GameStep.PRECOMBAT_MAIN) state = onwards(state);
        UUID inner = state.players().get(t.one).hand().stream().filter(id -> state(id).equals("Shahrazad")).findFirst().orElseThrow();
        state = resolveTop(cast(state, t.one, inner, null));
        assertEquals(2, RulesSequencer.subgames(state));
        state = sequencer.concede(keepBoth(state), t.two).state();
        assertEquals(1, RulesSequencer.subgames(state));
        assertEquals(10, life(state, t.two));
        assertEquals(Zone.GRAVEYARD, zone(state, inner));
        state = sequencer.concede(state, t.one).state();
        assertEquals(0, RulesSequencer.subgames(state));
        assertEquals(10, life(state, t.one));
        assertEquals(20, life(state, t.two));
        assertEquals(Zone.LIBRARY, zone(state, inner));
    }

    /** The name of a card, wherever it is. */
    private String state(UUID card) { return t.state(1, GameStep.UNTAP).cardDefinitions().get(t.state(1, GameStep.UNTAP).cardInstances().get(card).cardDefinitionId()).name(); }

    /** A spell that divides its damage is only offered when it can be paid for. */
    @Test
    void pyrotechnicsIsNotOfferedWithoutMana() {
        UUID pyrotechnics = hand(t.one, "Pyrotechnics");
        LegalChoices choices = new LegalChoices(sequencer);
        GameState rich = rich(main());
        assertTrue(choices.actions(rich, t.one).stream().anyMatch(action -> action.cardId().equals(pyrotechnics) && action.maximumTargets() == 4));
        assertTrue(choices.actions(pools(rich, ManaPool.empty(), null), t.one).stream().noneMatch(action -> action.cardId().equals(pyrotechnics)));
    }

    // Falling Star

    /** Casts it, aims, plays the blackjack alone and stands when it is enough. The seed decides the cards. */
    private GameState flipStar(RulesSequencer game, GameState start, UUID star, UUID... aims) {
        GameState state = game.castSpell(pools(start, ManaPool.of("RCC"), t.one), t.one, new CastRequest(star, null, 0, ManaPool.of("RCC"))).state();
        state = game.pass(game.pass(state, t.one).state(), t.two).state();
        assertEquals(ChoiceKind.ORB_AIM, game.pendingChoice(state).orElseThrow().kind());
        state = game.choose(state, t.one, List.of(aims)).state();
        PendingChoice asked = game.pendingChoice(state).orElseThrow();
        assertEquals(ChoiceKind.ORB_GENTLEMAN, asked.kind());
        assertEquals(List.of(star, t.one.value()), asked.options());
        state = game.choose(state, t.one, List.of()).state();
        while (game.pendingChoice(state).filter(choice -> choice.kind() == ChoiceKind.ORB_DRAW).isPresent()) {
            state = game.choose(state, t.one, state.scheduled().blackjack().total(t.one) < 14 + aims.length ? List.of(star) : List.of()).state();
        }
        assertEquals("Falling Star", state.scheduled().blackjack().card());
        return state;
    }

    /** The house rule of Chaos Orb. A hit is 3 damage to one creature, which is also tapped; a miss does nothing. */
    @Test
    void fallingStarIsDecidedByBlackjack() {
        UUID star = hand(t.one, "Falling Star"), giant = theirs("Hill Giant"), elemental = theirs("Air Elemental"), lions = mine("Savannah Lions"), ring = theirs("Sol Ring");
        GameState start = main();
        Set<Blackjack.Result> seen = new HashSet<>();
        for (int seed = 0; seed < 40; seed++) {
            RulesSequencer game = new RulesSequencer(new Random(seed));
            GameState state = flipStar(game, start, star, elemental);
            boolean hit = state.scheduled().blackjack().result() == Blackjack.Result.HIT;
            seen.add(state.scheduled().blackjack().result());
            assertTrue(game.pendingChoice(state).isEmpty());
            GameState other = flipStar(new RulesSequencer(new Random(seed)), start, star, giant);
            assertEquals(hit ? Zone.GRAVEYARD : Zone.BATTLEFIELD, zone(other, giant), "3 damage kills it");
            assertFalse(other.cardInstances().get(elemental).tapped());
            assertEquals(hit, state.cardInstances().get(elemental).tapped());
            assertEquals(hit ? 3 : 0, state.cardInstances().get(elemental).markedDamage());
            assertFalse(state.cardInstances().get(ring).tapped());
            assertEquals(List.of(Zone.BATTLEFIELD, Zone.BATTLEFIELD), List.of(zone(state, giant), zone(state, lions)));
            assertEquals(Zone.GRAVEYARD, zone(state, star));
            assertTrue(state.stack().isEmpty());
            assertEquals(t.one, state.priority().playerWithPriority().orElseThrow());
        }
        assertEquals(2, seen.size());
    }

    /** A creature that is dealt no damage is not tapped. */
    @Test
    void fallingStarDoesNotTapACreatureItCannotDamage() {
        UUID star = hand(t.one, "Falling Star"), knight = theirs("Repentant Blacksmith");
        GameState start = main();
        for (int seed = 0; seed < 40; seed++) {
            RulesSequencer game = new RulesSequencer(new Random(seed));
            GameState state = flipStar(game, start, star, knight);
            if (state.scheduled().blackjack().result() == Blackjack.Result.MISS) continue;
            assertEquals(Zone.BATTLEFIELD, zone(state, knight));
            assertFalse(state.cardInstances().get(knight).tapped());
            return;
        }
        fail("No flip hit");
    }

    /** Creatures that lie together are all hit or all missed, and each of them makes the blackjack harder. */
    @Test
    void fallingStarCanHitSeveralCreatures() {
        UUID star = hand(t.one, "Falling Star"), giant = theirs("Hill Giant"), elemental = theirs("Air Elemental"), knight = theirs("Repentant Blacksmith"), lions = mine("Savannah Lions");
        GameState start = main();
        Set<Blackjack.Result> seen = new HashSet<>();
        for (int seed = 0; seed < 40; seed++) {
            RulesSequencer game = new RulesSequencer(new Random(seed));
            GameState state = flipStar(game, start, star, elemental, giant, knight);
            Blackjack round = state.scheduled().blackjack();
            boolean hit = round.result() == Blackjack.Result.HIT;
            seen.add(round.result());
            assertEquals(17, round.lowestHit());
            assertEquals(round.total(t.one) >= 17 && round.total(t.one) <= 21, hit);
            assertEquals(hit ? Zone.GRAVEYARD : Zone.BATTLEFIELD, zone(state, giant));
            assertEquals(hit ? 3 : 0, state.cardInstances().get(elemental).markedDamage());
            assertEquals(hit, state.cardInstances().get(elemental).tapped());
            assertFalse(state.cardInstances().get(knight).tapped(), "Protection from red: no damage, so it is not tapped");
            assertEquals(Zone.BATTLEFIELD, zone(state, lions));
            assertTrue(state.stack().isEmpty());
        }
        assertEquals(2, seen.size());
    }

    /** A real flip hits all the creatures that were laid together, or none. */
    @Test
    void fallingStarCanBeFlippedForReal() {
        UUID star = hand(t.one, "Falling Star"), giant = theirs("Hill Giant"), elemental = theirs("Air Elemental");
        GameState state = resolveTop(cast(main(), t.one, star, null));
        state = sequencer.choose(state, t.one, List.of(giant, elemental)).state();
        state = sequencer.choose(state, t.one, List.of(t.one.value())).state();
        state = sequencer.choose(state, t.two, List.of(star)).state();
        GameState hit = sequencer.choose(state, t.one, List.of(star)).state(), miss = sequencer.choose(state, t.one, List.of()).state();
        assertEquals(List.of(Zone.GRAVEYARD, Zone.BATTLEFIELD), List.of(zone(hit, giant), zone(miss, giant)));
        assertEquals(List.of(3, 0), List.of(hit.cardInstances().get(elemental).markedDamage(), miss.cardInstances().get(elemental).markedDamage()));
        assertEquals(List.of(Zone.GRAVEYARD, Zone.GRAVEYARD), List.of(zone(hit, star), zone(miss, star)));
    }

    @Test
    void fallingStarCanBeAimedAtSixCreaturesAtMost() {
        UUID star = hand(t.one, "Falling Star");
        List<UUID> giants = new ArrayList<>();
        for (int i = 0; i < 7; i++) giants.add(theirs("Hill Giant"));
        GameState state = resolveTop(cast(main(), t.one, star, null));
        PendingChoice choice = sequencer.pendingChoice(state).orElseThrow();
        assertEquals(List.of(1, 6), List.of(choice.minimum(), choice.maximum()));
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(state, t.one, giants));
        assertThrows(GameRuleViolation.class, () -> sequencer.choose(state, t.one, List.of()));
        assertEquals(20, sequencer.choose(state, t.one, giants.subList(0, 6)).state().scheduled().blackjack().lowestHit());
    }

    /** Against an opponent, beating them is enough for one creature. For more of them, the total must be high enough too. */
    @Test
    void severalCreaturesNeedTheSameTotalAgainstAnOpponent() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        assertEquals(Blackjack.Result.HIT, against(List.of(a), "5♠", "7♥"));
        assertEquals(Blackjack.Result.MISS, against(List.of(a, b), "8♠", "7♥"));
        assertEquals(Blackjack.Result.HIT, against(List.of(a, b), "9♠", "7♥"));
    }

    /** The opponent has 11. */
    private Blackjack.Result against(List<UUID> aims, String... own) {
        return new Blackjack("Falling Star", t.one, aims, true, Map.of(t.one, List.of(own), t.two, List.of("5♦", "6♦")), Blackjack.Result.PLAYING).finish().result();
    }

    /** A copy made by Fork is flipped by the player who controls it, and then the original by its own caster. */
    @Test
    void aCopyOfFallingStarIsFlippedToo() {
        UUID star = hand(t.one, "Falling Star"), fork = hand(t.two, "Fork"), elemental = theirs("Air Elemental");
        GameState state = pools(cast(main(), t.one, star, null), ManaPool.of("RR"), t.two);
        state = sequencer.pass(state, t.one).state();
        state = resolveTop(sequencer.castSpell(state, t.two, new CastRequest(fork, state.stack().getFirst().objectId(), 0, ManaPool.of("RR"))).state());
        List<PlayerId> flippers = new ArrayList<>();
        while (!state.stack().isEmpty()) {
            if (state.priority().isOpen()) {
                state = sequencer.pass(state, state.priority().playerWithPriority().orElseThrow()).state();
                continue;
            }
            PendingChoice choice = sequencer.pendingChoice(state).orElseThrow();
            if (choice.kind() == ChoiceKind.ORB_GENTLEMAN) flippers.add(choice.playerId());
            boolean chooses = choice.kind() == ChoiceKind.ORB_AIM;
            state = sequencer.choose(state, choice.playerId(), choice.minimum() == 0 ? List.of() : List.of(chooses ? elemental : choice.options().getFirst())).state();
        }
        assertEquals(List.of(t.two, t.one), flippers);
        assertEquals(Zone.GRAVEYARD, zone(state, star));
    }

    @Test
    void fallingStarCanHitNothingWithoutCreatures() {
        UUID star = hand(t.one, "Falling Star");
        theirs("Sol Ring");
        GameState state = resolveTop(sequencer.castSpell(pools(main(), ManaPool.of("RCC"), t.one), t.one, new CastRequest(star, null, 0, ManaPool.of("RCC"))).state());
        assertTrue(sequencer.pendingChoice(state).isEmpty());
        assertNull(state.scheduled().blackjack(), "There is nothing to play for");
        assertEquals(Zone.GRAVEYARD, zone(state, star));
    }

    // Helpers

    GameState useKey(GameState state, PlayerId player, UUID permanent, String part, UUID target) {
        String key = sequencer.project(state).characteristics(permanent).abilities().stream().filter(one -> one.startsWith("activated:") && one.contains(part)).findFirst().orElseThrow();
        return sequencer.activateAbility(rich(state), player, permanent, key, target).state();
    }

    UUID option(GameState state, String label) {
        return sequencer.pendingChoice(state).orElseThrow().labels().entrySet().stream().filter(entry -> entry.getValue().equals(label)).findFirst()
                .orElseThrow(() -> new AssertionError("No option " + label + " in " + sequencer.pendingChoice(state).orElseThrow().labels().values())).getKey();
    }

    boolean has(GameState state, UUID permanent, String ability) { return sequencer.project(state).characteristics(permanent).abilities().contains(ability); }
}
