package org.osswe.mtg.engine;

import org.osswe.mtg.card.CardDefinition;
import org.osswe.mtg.engine.EngineEvent.EventType;
import org.osswe.mtg.game.*;
import org.osswe.mtg.game.Scheduled.Fact;
import org.osswe.mtg.game.Scheduled.Shield;
import org.osswe.mtg.game.StackObject.Memory;
import org.osswe.mtg.game.StackObject.TargetReference;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/** Rules that only one card, or a very small group of cards, has. The amount of the step {@code unique} is the name used here. */
final class UniqueEffects {
    private final Effects effects;
    private final RandomGenerator random;
    private final Function<GameState, DerivedGameState> project;

    UniqueEffects(Effects effects, RandomGenerator random, Function<GameState, DerivedGameState> project) {
        this.effects = effects;
        this.random = random;
        this.project = project;
    }

    /** @param about what the filter of the step names */
    GameState apply(GameState state, DerivedGameState derived, StackObject object, SpellAbility step, List<UUID> about, List<EngineEvent> events) {
        PlayerId you = object.controllerId();
        UUID source = Amounts.source(object);
        return switch (name(step)) {
            // Vesuvan Doppelganger becomes a copy of the target.
            case "copy_again" -> about.isEmpty() || object.source() == null || !state.cardInstances().get(source).matches(object.source().object())
                    ? state : PausedEffects.copy(state, source, about.getFirst(), false);
            // Mirror Universe
            case "exchange_life" -> {
                if (about.isEmpty()) yield state;
                PlayerState one = state.players().get(you), two = state.players().get(new PlayerId(about.getFirst()));
                yield Zones.withPlayer(Zones.withPlayer(state, one.withLifeTotal(two.lifeTotal())), two.withLifeTotal(one.lifeTotal()));
            }
            // Martyr's Cry: "For each creature exiled this way, its controller draws a card."
            case "exile_creatures" -> {
                GameState next = state;
                Map<PlayerId, Integer> exiled = new HashMap<>();
                for (CardObjectReference creature : Targets.all("creature " + word(step), you, source, state, derived)) {
                    exiled.merge(derived.characteristics(creature.instanceId()).controllerId(), 1, Integer::sum);
                    next = Zones.move(next, creature.instanceId(), Zone.EXILE, null, next.stack());
                }
                for (PlayerId player : Effects.turnOrder(state)) next = effects.draw(next, player, exiled.getOrDefault(player, 0), events);
                yield next;
            }
            // Shimian Night Stalker takes the damage from the target.
            case "take_damage_from" -> {
                if (about.isEmpty() || !state.cardInstances().get(source).matches(object.source().object())) yield state;
                Shield shield = new Shield(you.value(), null, -1, false, "", about.getFirst(), "redirect", source);
                yield state.withScheduled(state.scheduled().with(edit -> edit.shields.add(shield)));
            }
            // Farrel's Mantle: the enchanted creature deals damage equal to its power plus 2.
            case "enchanted_strikes" -> {
                CardObjectReference host = Amounts.source(object) == null ? null : TriggeredAbilities.enchanted(state, state.cardInstances().get(source)).map(CardInstance::objectReference).orElse(null);
                DerivedCharacteristics striker = host == null ? null : Amounts.characteristics(state, derived, host.instanceId());
                yield about.isEmpty() || striker == null || striker.power() == null ? state
                        : Damage.deal(state, derived, host.instanceId(), striker.controllerId(), about.getFirst(), striker.power() + 2, false, events);
            }
            // Tracker: the target deals damage equal to its power to the source.
            case "strike_back" -> {
                UUID target = Effects.firstTarget(object);
                DerivedCharacteristics striker = target == null ? null : Amounts.characteristics(state, derived, target);
                yield striker == null || striker.power() == null ? state
                        : Damage.deal(state, derived, target, striker.controllerId(), source, striker.power(), false, events);
            }
            // Sindbad: "Draw a card and reveal it. If it isn't a land card, discard it."
            case "draw_and_keep_land" -> {
                List<UUID> library = state.players().get(you).library();
                GameState next = effects.draw(state, you, 1, events);
                if (library.isEmpty()) yield next;
                UUID drawn = library.getFirst();
                events.add(EngineEvent.of(EventType.CARD_REVEALED, you.value(), drawn));
                yield Effects.definition(next, drawn).isLand() || next.cardInstances().get(drawn).zone() != Zone.HAND ? next
                        : Zones.discard(next, you, List.of(drawn), events);
            }
            default -> choices(state, derived, object, step, about, events);
        };
    }

    // Targets that depend on each other

    /** Refuses targets that are legal one by one, but do not fit together. */
    static void requireTogether(String effect, GameState state, DerivedGameState derived, PlayerId you, List<UUID> chosen) {
        if (!Set.of("glyph_of_delusion", "gauntlets").contains(effect)) return;
        List<DerivedCharacteristics> both = chosen.stream().map(derived::characteristics).filter(Objects::nonNull).toList();
        boolean fits = both.size() == 2 && chosen.stream().distinct().count() == 2 && (effect.equals("gauntlets") ? exchangeable(both.get(0), both.get(1), you) || exchangeable(both.get(1), both.get(0), you)
                : blockedByWall(state, derived, chosen.get(0), chosen.get(1)) || blockedByWall(state, derived, chosen.get(1), chosen.get(0)));
        if (!fits) throw new GameRuleViolation("These targets do not fit together");
    }

    private static boolean exchangeable(DerivedCharacteristics mine, DerivedCharacteristics other, PlayerId you) {
        return mine.controllerId().equals(you) && !other.controllerId().equals(you)
                && Set.of("Artifact", "Creature", "Land").stream().anyMatch(type -> mine.cardTypes().contains(type) && other.cardTypes().contains(type));
    }

    private static boolean blockedByWall(GameState state, DerivedGameState derived, UUID wall, UUID attacker) {
        return derived.characteristics(wall).subtypes().contains("Wall") && state.scheduled().facts("blocked").stream()
                .anyMatch(fact -> attacker.equals(fact.target()) && fact.card().instanceId().equals(wall));
    }

    /** Pyrotechnics: one target for each of the 4 damage. With fewer names than that, the damage is spread evenly. */
    static List<UUID> divideFour(List<UUID> chosen) {
        if (chosen.size() > 4) throw new GameRuleViolation("There can be at most 4 targets");
        List<UUID> each = new ArrayList<>(chosen);
        for (int i = 0; each.size() < 4; i++) each.add(chosen.get(i % chosen.size()));
        return each;
    }

    // The rest

    private GameState choices(GameState state, DerivedGameState derived, StackObject object, SpellAbility step, List<UUID> about, List<EngineEvent> events) {
        PlayerId you = object.controllerId(), opponent = Effects.opponentOf(state, you);
        UUID source = Amounts.source(object), first = about.isEmpty() ? null : about.getFirst(), noted = Effects.noted(object);
        List<UUID> chosen = object.memory().chosen();
        boolean present = object.source() != null && state.cardInstances().get(source) != null && state.cardInstances().get(source).matches(object.source().object());
        if (step.amount().startsWith(REVEAL_FOUR)) return revealFour(state, derived, you, step.amount().substring(REVEAL_FOUR.length()), events);
        if (step.amount().startsWith(TAKE_FROM)) return takeFrom(state, object, step.amount().substring(TAKE_FROM.length()));
        return switch (name(step)) {
            // Shahrazad. RulesSequencer starts the subgame.
            case "subgame" -> state.withScheduled(state.scheduled().pause(Scheduled.PauseReason.SUBGAME, you, 0));

            // Word of Command
            case "command_hand" -> Command.showHand(state, object);
            case "command_targets" -> Command.offerTargets(state, derived, object);
            case "command_aim" -> Command.aim(state, derived, object);
            case "command_lands" -> Command.offerLands(state, derived, object);
            case "command_play" -> Command.play(state, object, project, events);

            // Illusionary Mask
            case "mask_cards" -> Effects.remember(state, memory -> memory.withChosen(FaceDown.castable(state, object)));
            case "cast_masked" -> object.memory().chosen().isEmpty() ? state : FaceDown.cast(state, object.memory().chosen().getFirst(), you, events);

            case "hack", "sleight" -> {
                List<String> options = TextChange.options(state, first, step.amount());
                yield options.isEmpty() ? state : TextChange.apply(state, first, options.get(Math.min(object.memory().numbers().getOrDefault("option", 0), options.size() - 1)));
            }

            // Remembering a card that was chosen, while something else is chosen
            case "note_card" -> note(state, derived, chosen.isEmpty() ? null : chosen.getFirst());

            // Draws and discards that are replaced
            case "draw_on" -> effects.drawOn(state, object);
            case "discard_to_library" -> {
                List<UUID> held = Effects.held(object, "held ");
                List<UUID> rest = held.stream().filter(id -> !chosen.contains(id) && state.cardInstances().get(id).zone() == Zone.HAND).toList();
                boolean byOpponent = object.memory().numbers().getOrDefault("by_opponent", 0) > 0;
                GameState next = rest.isEmpty() ? state : effects.discardNow(state, you, rest, byOpponent, events);
                for (UUID id : chosen.reversed()) {
                    // The card is not shown, because it goes to a hidden zone.
                    events.add(EngineEvent.of(EventType.CARD_DISCARDED, you.value(), null));
                    next = Zones.toLibrary(next, id, true);
                }
                yield Effects.discarded(next, you, chosen, byOpponent);
            }
            case "top_cards" -> {
                List<UUID> library = state.players().get(you).library(), top = library.subList(0, Math.min(library.size(), object.chosenX()));
                yield Effects.remember(state, memory -> {
                    Memory all = memory.withChosen(top);
                    for (UUID id : top) all = all.with("held " + id, 1);
                    return all;
                });
            }
            case "rest_to_bottom" -> {
                List<UUID> rest = new ArrayList<>(Effects.held(object, "held "));
                rest.removeAll(chosen);
                Collections.shuffle(rest, random);
                GameState next = state;
                for (UUID id : rest) next = Zones.toLibrary(next, id, false);
                yield next;
            }
            // What is left of "take_from", so that the player can put it in an order.
            case "rest" -> {
                List<UUID> held = Effects.held(object, "held ");
                yield Effects.remember(state, memory -> memory.withChosen(state.players().get(you).library().stream().filter(held::contains).toList()));
            }
            case "from_outside" -> Effects.fromOutside(state, object);
            case "next_draw" -> fact(state, new Fact("next_draw", you, Effects.reference(state, source), null, object.chosenX()));

            // Copies
            case "become_copy" -> first == null ? state : PausedEffects.copy(state, source, first, true);
            case "fork" -> {
                StackObject original = state.stack().stream().filter(one -> one.objectId().equals(first)).findFirst().orElse(null);
                yield original == null ? state : copySpell(state, original, you, Set.of(TextChange.letter(word(step))));
            }
            case "copy_this" -> copySpell(state, object, new PlayerId(first), null);
            // Storm. The spells before this one are counted in the order they were cast, whoever cast them.
            case "storm_count" -> {
                List<Fact> cast = state.scheduled().facts("cast");
                int before = 0;
                for (int i = 0; i < cast.size(); i++) if (object.source().object().equals(cast.get(i).card())) before = i;
                int count = before, aims = cast(state, object).targets().size();
                yield Effects.remember(state, memory -> memory.with("copies", count).with("aims", aims));
            }
            case "copy_cast", "copy_cast_all" -> {
                int left = object.memory().numbers().get("copies"), now = step.amount().equals("copy_cast") ? 1 : left;
                GameState next = state;
                for (int i = 0; i < now; i++) next = copySpell(next, cast(state, object), you, null);
                yield Effects.remember(next, memory -> memory.with("copies", left - now).with("copied", memory.numbers().getOrDefault("copied", 0) + now));
            }
            case "token_copy" -> {
                if (first == null) yield state;
                CardDefinition original = TextChange.original(state, first);
                CardInstance token = CardInstance.token(UUID.randomUUID(), original.oracleId(), you, you, state.revision() + 1).withCounters("note:created_by=" + source, 1);
                GameState next = state.withToken(original, token);
                next = Zones.withCard(next, Zones.entering(next, token));
                yield Effects.entered(next, token.instanceId(), you);
            }

            // What a spell lets a player do for the rest of the turn
            case "channel" -> fact(state, new Fact("granted activated:life1::add_mana:C:", you, Effects.origin(state, object).objectReference(), null, 1));
            case "guardian" -> first == null ? state
                    : fact(state, new Fact("granted activated:1::prevent_damage:1:@granted_target", you, Effects.origin(state, object).objectReference(), first, 1));

            // Combat
            case "block" -> {
                if (first == null || chosen.isEmpty() || state.combat() == null || state.cardInstances().get(first).zone() != Zone.BATTLEFIELD) yield state;
                CardObjectReference attacker = Effects.reference(state, chosen.getFirst());
                yield withBlocks(state, Map.of(Effects.reference(state, first), List.copyOf(state.combat().bandOf(attacker))), events);
            }
            case "swap_blocks" -> {
                if (about.size() != 2 || state.combat() == null) yield state;
                CardObjectReference one = Effects.reference(state, about.get(0)), two = Effects.reference(state, about.get(1));
                if (!state.combat().blocks().keySet().containsAll(List.of(one, two))) yield state;
                List<CardObjectReference> ones = state.combat().attackersBlockedBy(one), twos = state.combat().attackersBlockedBy(two);
                boolean possible = twos.stream().allMatch(attacker -> CombatEngine.canBlock(state, derived, state.cardInstances().get(about.get(0)), attacker))
                        && ones.stream().allMatch(attacker -> CombatEngine.canBlock(state, derived, state.cardInstances().get(about.get(1)), attacker));
                yield possible ? withBlocks(state, Map.of(one, twos, two, ones), events) : state;
            }
            case "clear_piles" -> without(state, Set.of("left_pile", "left_attacker", "river"));

            // Cards that are exiled for as long as something lasts, or until it says otherwise
            case "exile_linked" -> {
                GameState next = state;
                for (UUID id : about) next = exile(next, id, Map.of(link(object), 1));
                yield next;
            }
            case "exile_top" -> {
                List<UUID> library = state.players().get(you).library();
                yield library.isEmpty() ? state : exile(state, library.getFirst(), Map.of(link(object), 1, "note:face_down", 1));
            }
            case "return_linked" -> {
                GameState next = state;
                for (UUID id : linked(state, object)) next = Effects.enter(next, id, state.cardInstances().get(id).ownerId());
                yield next;
            }
            case "linked_to_hand" -> moveLinked(state, object, Zone.HAND);
            case "linked_to_graveyard" -> moveLinked(state, object, Zone.GRAVEYARD);
            case "sacrifice_this" -> Effects.remember(present ? Effects.sacrifice(state, derived, source) : state, memory -> memory.with("yes", present ? 1 : 0));
            case "coffin" -> first == null ? state : closeCoffin(state, object, first);
            case "open_coffin" -> openCoffin(state, object);
            case "phase_out" -> first == null || !present ? state : phaseOut(state, link(object), first);
            case PHASE_OUT_ARTIFACT -> first == null ? state : phaseOut(state, UNTIL_UNTAP, first);
            case "phase_in" -> phaseIn(state, object);
            case "scream" -> {
                CardInstance hallow = state.cardInstances().get(source);
                if (!present || hallow.counters("scream") == 0) yield state;
                GameState next = Zones.withCard(state, hallow.withCounters("scream", hallow.counters("scream") - 1));
                if (hallow.counters("scream") > 1) yield next;
                next = Zones.move(next, source, Zone.GRAVEYARD, null, next.stack());
                List<UUID> creatures = Effects.turnOrder(state).stream().flatMap(player -> state.players().get(player).graveyard().stream())
                        .filter(id -> !state.cardInstances().get(id).token() && derived.characteristics(id).isCreature()).toList();
                for (UUID id : creatures) next = Effects.enter(next, id, state.cardInstances().get(id).ownerId());
                yield next;
            }
            case "rise" -> present ? Effects.enter(state, source, you) : state;

            // Auras that move
            case "animate" -> {
                CardObjectReference body = present ? state.cardInstances().get(source).attachedTo() : null;
                if (body == null || !state.cardInstances().get(body.instanceId()).matches(body) || state.cardInstances().get(body.instanceId()).zone() != Zone.GRAVEYARD) yield state;
                GameState next = Effects.enter(state, body.instanceId(), you);
                yield Zones.withCard(next, next.cardInstances().get(source).attachTo(Effects.reference(next, body.instanceId())).withCounters(StateBasedActionEngine.ANIMATED, 1));
            }
            case "attach" -> first == null || !present ? state : attach(state, source, first);
            case "move_aura" -> {
                UUID aura = Effects.firstTarget(object);
                yield first == null || aura == null || state.cardInstances().get(aura).zone() != Zone.BATTLEFIELD ? state : attach(state, aura, first);
            }
            case "return_aura" -> {
                CardInstance card = state.cardInstances().get(source);
                if (card.zone() != Zone.GRAVEYARD || card.zoneChangeCount() != object.source().object().zoneChangeCount() + 1) yield state;
                GameState next = Zones.move(state, source, Zone.BATTLEFIELD, you, state.stack());
                if (first != null) yield attach(next, source, first);
                // "It loses 'enchant creature' and gains" this ability instead.
                CardDefinition printed = Effects.definition(state, source);
                CardDefinition alone = new CardDefinition(id("not an Aura: " + printed.oracleId()), printed.name(), printed.manaCost(), "Enchantment",
                        "At the beginning of that player's upkeep, this enchantment deals 1 damage to that player.", printed.colors(), null, null,
                        Set.of("when:upkeep each:noted_player:damage:1:@active"));
                next = next.withCopy(source, alone);
                yield Zones.withCard(next, next.cardInstances().get(source).withCounters("note:player=" + object.memory().player().value(), 1));
            }

            // Control
            case "gauntlets" -> {
                if (about.size() != 2 || !(exchangeable(derived.characteristics(about.get(0)), derived.characteristics(about.get(1)), you)
                        || exchangeable(derived.characteristics(about.get(1)), derived.characteristics(about.get(0)), you))) yield state;
                GameState next = exchange(state, derived, about.get(0), about.get(1));
                Set<CardObjectReference> auras = new LinkedHashSet<>();
                for (UUID id : about) attachedTo(state, id).forEach(aura -> auras.add(aura.objectReference()));
                yield Destruction.destroyAll(next, derived, auras, true);
            }
            case "swap_noted" -> noted == null || first == null ? state : exchange(state, derived, noted, first);

            // Counters and damage
            case "glyph_of_delusion" -> {
                UUID blocked = about.stream().filter(id -> state.scheduled().facts("blocked").stream().anyMatch(fact -> id.equals(fact.target())
                        && (about.size() < 2 || about.contains(fact.card().instanceId())))).findFirst().orElse(null);
                Integer power = blocked == null ? null : derived.characteristics(blocked).power();
                if (power == null || power <= 0) yield state;
                CardInstance card = state.cardInstances().get(blocked);
                GameState next = Zones.withCard(state, card.withCounters("glyph", card.counters("glyph") + power));
                yield TemporaryEffects.addLasting(next, "when:upkeep you::remove_counters:1 glyph:@this", Integer::parseInt, Set.of(card.objectReference()), null, "forever", you);
            }
            case "mire" -> {
                if (first == null) yield state;
                CardInstance land = state.cardInstances().get(first);
                GameState next = Zones.withCard(state, land.withCounters("mire", land.counters("mire") + 1).withCounters("note:mired_by=" + source, 1));
                yield TemporaryEffects.addLasting(next, "land=" + word(step), Integer::parseInt, Set.of(land.objectReference()), null, "while_mire", you);
            }
            case "unmire" -> first == null ? state : Zones.withCard(state, state.cardInstances().get(first).withCounters("note:mired_by=" + source, 0));
            case "divide_four" -> {
                GameState next = state;
                for (UUID id : new LinkedHashSet<>(about)) next = Damage.deal(next, derived, source, you, id, Collections.frequency(about, id), false, events);
                yield next;
            }
            case "pentacle" -> first == null || noted == null ? state : shield(state, new Shield(you.value(), null, -1, true, "", noted, "redirect", first));
            case "personal" -> present ? shield(state, new Shield(source, Effects.reference(state, source), 1, false, "", null, "redirect", state.cardInstances().get(source).ownerId().value())) : state;
            case "mana_clash" -> {
                GameState next = state;
                while (first != null) {
                    boolean yours = random.nextBoolean(), theirs = random.nextBoolean();
                    events.add(new EngineEvent(EventType.COIN_FLIPPED, you.value(), source, null, yours ? 1 : 0, null));
                    events.add(new EngineEvent(EventType.COIN_FLIPPED, first, source, null, theirs ? 1 : 0, null));
                    if (yours && theirs) break;
                    if (!yours) next = Damage.deal(next, derived, source, you, you.value(), 1, false, events);
                    if (!theirs) next = Damage.deal(next, derived, source, you, first, 1, false, events);
                }
                yield next;
            }
            // Backdraft: the sorceries that were cast this turn, and half the damage that the chosen one has dealt
            case "sorceries_cast" -> {
                List<UUID> cast = state.scheduled().facts("cast_sorcery").stream().map(fact -> fact.card().instanceId()).distinct().toList();
                yield Effects.remember(state, memory -> memory.withChosen(cast));
            }
            case "backdraft" -> {
                if (first == null) yield state;
                int dealt = state.scheduled().facts("damage").stream().filter(fact -> fact.card() != null && fact.card().instanceId().equals(first)).mapToInt(Fact::amount).sum();
                PlayerId caster = state.scheduled().facts("cast_sorcery").stream().filter(fact -> fact.card().instanceId().equals(first)).findFirst().orElseThrow().player();
                yield Damage.deal(state, derived, source, you, caster.value(), dealt / 2, false, events);
            }

            // Spells
            case "equinox" -> {
                StackObject spell = state.stack().stream().filter(one -> one.objectId().equals(first)).findFirst().orElse(null);
                yield spell == null || !destroysLand(state, derived, spell, you) ? state : Effects.counter(state, spell, events);
            }
            case "new_target_player" -> {
                StackObject spell = state.stack().stream().filter(one -> one.objectId().equals(first)).findFirst().orElse(null);
                if (spell == null) yield state;
                Optional<TargetReference> target = new SpellEngine().findTarget(state, derived, spell, opponent.value());
                yield target.isEmpty() ? state : Zones.withStack(state, state.stack().stream().map(one -> one == spell ? one.withTargets(List.of(target.get())) : one).toList());
            }

            // Lands and mana
            // Vision Charm. Only the lands that have the type now are changed, and not those that come later this turn.
            case "change_lands" -> {
                String from = landTypes(state, derived).get(object.memory().numbers().get("from")), to = TextChange.LANDS.get(object.memory().numbers().getOrDefault("option", 0));
                Set<CardObjectReference> lands = new HashSet<>();
                state.players().values().forEach(player -> player.battlefield().stream().filter(id -> derived.characteristics(id).isLand()
                        && derived.characteristics(id).subtypes().contains(from)).forEach(id -> lands.add(Effects.reference(state, id))));
                yield TemporaryEffects.add(state, "land=" + to, Integer::parseInt, lands);
            }
            case "forget_spared" -> without(state, Set.of("spared", "unpaid"));
            case "spare_active", "spare_other" -> {
                PlayerId payer = step.amount().equals("spare_active") ? state.activePlayerId() : Effects.opponentOf(state, state.activePlayerId());
                PlayerState player = state.players().get(payer);
                GameState next = Zones.withPlayer(state, player.withLifeTotal(player.lifeTotal() - chosen.size()));
                for (UUID id : chosen) next = fact(next, new Fact("spared", payer, Effects.reference(state, id), id, 1));
                yield next;
            }
            case "next_land" -> {
                PlayerId player = first == null ? null : new PlayerId(first);
                yield note(state, derived, player == null ? null : state.players().get(player).battlefield().stream().filter(id -> derived.characteristics(id).isLand()
                        && !Effects.manaOptions(state, derived, player, id).isEmpty()).findFirst().orElse(null));
            }
            case "tap_noted" -> {
                List<ManaAbility> abilities = List.copyOf(Effects.manaOptions(state, derived, new PlayerId(first), noted).values());
                EngineResult made = new SpellEngine().makeMana(state, derived, new PlayerId(first), noted,
                        abilities.get(Math.min(object.memory().numbers().getOrDefault("option", 0), abilities.size() - 1)));
                events.addAll(made.events());
                yield made.state();
            }
            case "take_mana" -> {
                if (first == null || first.equals(you.value())) yield state;
                PlayerState from = state.players().get(new PlayerId(first)), to = state.players().get(you);
                yield Zones.withPlayer(Zones.withPlayer(state, from.withManaPool(ManaPool.empty())), to.withManaPool(to.manaPool().plus(from.manaPool())));
            }

            // Cards in hands and libraries
            case "put_noted" -> {
                if (noted == null || !Set.of(Zone.HAND, Zone.LIBRARY).contains(state.cardInstances().get(noted).zone())) yield state;
                boolean aura = object.memory().numbers().getOrDefault("aura", 0) > 0;
                if (aura && (chosen.isEmpty() || chosen.getFirst().equals(noted))) yield state;
                GameState next = Effects.enter(state, noted, state.cardInstances().get(noted).ownerId());
                if (next.cardInstances().get(noted).zone() != Zone.BATTLEFIELD) yield state;
                yield Effects.remember(aura ? attach(next, noted, chosen.getFirst()) : next, memory -> memory.with("moves", 1));
            }
            case "bury_noted" -> noted == null ? state : Zones.move(state, noted, Zone.GRAVEYARD, null, state.stack());
            // It never was on the battlefield, so nothing sees it leave.
            case "bury_this" -> Zones.move(state, source, Zone.GRAVEYARD, null, state.stack());
            case "sacrifice_chosen" -> {
                if (chosen.isEmpty()) yield state;
                int value = derived.characteristics(chosen.getFirst()).manaCost().manaValue();
                yield Effects.remember(Effects.sacrifice(state, derived, chosen.getFirst()), memory -> memory.with("price", value).with("able", 1));
            }
            case "exile_paid" -> {
                GameState next = state;
                for (UUID id : java.util.stream.Stream.concat(java.util.stream.Stream.of(source), chosen.stream()).distinct().toList()) {
                    if (next.cardInstances().containsKey(id) && next.cardInstances().get(id).zone() == Zone.GRAVEYARD) next = Zones.move(next, id, Zone.EXILE, null, next.stack());
                }
                yield next;
            }
            case "reveal_at_random" -> {
                List<UUID> hand = first == null ? List.of() : state.players().get(new PlayerId(first)).hand();
                if (hand.isEmpty()) yield note(state, derived, null);
                UUID card = hand.get(random.nextInt(hand.size()));
                events.add(EngineEvent.of(EventType.CARD_REVEALED, first, card));
                int price = derived.characteristics(card).isLand() ? 1 : derived.characteristics(card).manaCost().manaValue();
                int able = state.players().get(new PlayerId(first)).lifeTotal() >= price ? 1 : 0;
                yield Effects.remember(note(state, derived, card), memory -> memory.with("price", price).with("able", able));
            }
            case "discard_noted" -> noted == null || state.cardInstances().get(noted).zone() != Zone.HAND ? state
                    : effects.discard(state, state.cardInstances().get(noted).ownerId(), List.of(noted), events);
            // Cursed Scroll
            case "reveal_named" -> {
                List<UUID> hand = state.players().get(you).hand();
                if (hand.isEmpty()) yield Effects.remember(state, memory -> memory.with("yes", 0));
                UUID card = hand.get(random.nextInt(hand.size()));
                events.add(EngineEvent.of(EventType.CARD_REVEALED, you.value(), card));
                boolean named = derived.characteristics(card).name().equals(GameSetup.pool(state).names().get(object.memory().numbers().getOrDefault("option", 0)));
                yield Effects.remember(state, memory -> memory.with("yes", named ? 1 : 0));
            }
            case "nebuchadnezzar" -> {
                if (first == null) yield state;
                PlayerId player = new PlayerId(first);
                List<UUID> hand = new ArrayList<>(state.players().get(player).hand());
                Collections.shuffle(hand, random);
                List<UUID> revealed = hand.subList(0, Math.min(hand.size(), object.chosenX()));
                revealed.forEach(id -> events.add(EngineEvent.of(EventType.CARD_REVEALED, first, id)));
                String name = GameSetup.pool(state).names().get(object.memory().numbers().getOrDefault("option", 0));
                yield effects.discard(state, player, revealed.stream().filter(id -> derived.characteristics(id).name().equals(name)).toList(), events);
            }
            case "sphinx" -> {
                List<UUID> library = first == null ? List.of() : state.players().get(new PlayerId(first)).library();
                if (library.isEmpty()) yield state;
                events.add(EngineEvent.of(EventType.CARD_REVEALED, first, library.getFirst()));
                String name = GameSetup.pool(state).names().get(object.memory().numbers().getOrDefault("option", 0));
                yield Zones.move(state, library.getFirst(), derived.characteristics(library.getFirst()).name().equals(name) ? Zone.HAND : Zone.GRAVEYARD, null, state.stack());
            }
            case "remove_enchantments" -> {
                List<CardInstance> all = state.cardInstances().values().stream().filter(card -> card.zone() == Zone.BATTLEFIELD
                        && derived.characteristics(card.instanceId()).cardTypes().contains("Enchantment")).filter(card -> {
                            CardInstance host = TriggeredAbilities.enchanted(state, card).orElse(null);
                            return card.controllerId().equals(you) || host != null && (host.controllerId().equals(you)
                                    || state.combat() != null && state.combat().attackers().contains(host.objectReference()));
                        }).sorted(Comparator.comparing(CardInstance::instanceId)).toList();
                GameState next = state;
                Set<CardObjectReference> others = new LinkedHashSet<>();
                for (CardInstance card : all) {
                    boolean attached = card.attachedTo() != null;
                    if (card.ownerId().equals(you) && (attached || card.controllerId().equals(you))) next = Zones.move(next, card.instanceId(), Zone.HAND, null, next.stack());
                    else others.add(card.objectReference());
                }
                yield Destruction.destroyAll(next, derived, others, true);
            }
            default -> throw new IllegalStateException("Unknown effect: " + step.amount());
        };
    }

    // Helpers

    private static final String REVEAL_FOUR = "reveal_four ";

    /** Reveals the top four cards and puts those that match into the hand. The rest are chosen, so that the player can put them in an order. */
    private static GameState revealFour(GameState state, DerivedGameState derived, PlayerId you, String filter, List<EngineEvent> events) {
        List<UUID> library = state.players().get(you).library(), rest = new ArrayList<>();
        GameState next = state;
        for (UUID id : List.copyOf(library.subList(0, Math.min(library.size(), 4)))) {
            events.add(EngineEvent.of(EventType.CARD_REVEALED, you.value(), id));
            if (Targets.matches(filter, you, id, state, id, derived.characteristics(id))) next = Zones.move(next, id, Zone.HAND, null, next.stack());
            else rest.add(id);
        }
        return Effects.remember(next, memory -> memory.withChosen(rest));
    }

    private static final String TAKE_FROM = "take_from ";

    /** Looks at this many cards from the top of the library, or X of them, before one of them is chosen. */
    private static GameState takeFrom(GameState state, StackObject object, String count) {
        List<UUID> library = state.players().get(object.controllerId()).library();
        List<UUID> top = library.subList(0, Math.min(library.size(), count.equals("X") ? object.chosenX() : Integer.parseInt(count)));
        return Effects.remember(state, memory -> {
            Memory all = memory.withChosen(top);
            for (UUID id : top) all = all.with("held " + id, 1);
            return all;
        });
    }

    /** The basic land types, and the others that a land has now. Any other choice would do nothing. */
    static List<String> landTypes(GameState state, DerivedGameState derived) {
        SequencedSet<String> types = new LinkedHashSet<>(TextChange.LANDS);
        state.players().values().stream().flatMap(player -> player.battlefield().stream()).map(derived::characteristics).filter(DerivedCharacteristics::isLand)
                .flatMap(land -> land.subtypes().stream()).filter(ContinuousEffectEngine.LAND_TYPES::contains).sorted().forEach(types::add);
        return List.copyOf(types);
    }

    private static final String CAST_WITH_X = "cast_x", CAST_AS = "cast_as ", CAST_AT = "cast_at ";

    /** What a spell was when it was cast, for an ability that copies it after it may have left the stack. */
    static Memory remembering(Memory memory, StackObject spell) {
        Memory all = memory.with(CAST_WITH_X, spell.chosenX());
        if (spell.abilityKey() != null) all = all.with(CAST_AS + spell.abilityKey(), 1);
        for (int i = 0; i < spell.targets().size(); i++) {
            TargetReference target = spell.targets().get(i);
            all = all.with("%s%03d %s %s %s".formatted(CAST_AT, i, target.targetType(), target.targetId(), target.expectedZoneChangeCount()), 1);
        }
        return all;
    }

    /** The spell that the ability was triggered by, or what is remembered of it. */
    private static StackObject cast(GameState state, StackObject trigger) {
        UUID id = trigger.memory().event().targetId();
        Set<String> names = trigger.memory().numbers().keySet();
        return state.stack().stream().filter(one -> one.objectId().equals(id)).findFirst().orElseGet(() -> new StackObject(id, StackObjectKind.SPELL, trigger.controllerId(),
                trigger.sourceCardInstanceId(), null, names.stream().filter(name -> name.startsWith(CAST_AS)).map(name -> name.substring(CAST_AS.length())).findFirst().orElse(null),
                names.stream().filter(name -> name.startsWith(CAST_AT)).sorted().map(name -> name.split(" ")).map(words -> new TargetReference(words[2], UUID.fromString(words[3]),
                        words[4].equals("null") ? null : Long.valueOf(words[4]))).toList(), null, null, trigger.memory().numbers().get(CAST_WITH_X)));
    }

    private static String name(SpellAbility step) { return TextChange.WORD_LAST.matcher(step.amount()).replaceFirst(""); }

    /** The color or land type after the name, which Magical Hack and Sleight of Mind can change. */
    private static String word(SpellAbility step) { return step.amount().substring(name(step).length() + 1); }

    private static UUID id(String text) { return UUID.nameUUIDFromBytes(text.getBytes(StandardCharsets.UTF_8)); }

    private static GameState fact(GameState state, Fact fact) { return state.withScheduled(state.scheduled().with(edit -> edit.facts.add(fact))); }

    private static GameState without(GameState state, Set<String> facts) {
        return state.withScheduled(state.scheduled().with(edit -> edit.facts.removeIf(fact -> facts.contains(fact.key()))));
    }

    private static GameState shield(GameState state, Shield shield) { return state.withScheduled(state.scheduled().with(edit -> edit.shields.add(shield))); }

    /** Remembers this card instead of the one before it; null for none. */
    private static GameState note(GameState state, DerivedGameState derived, UUID card) {
        DerivedCharacteristics c = card == null ? null : derived.characteristics(card);
        return Effects.remember(state, memory -> {
            Memory next = memory;
            for (String name : memory.numbers().keySet()) if (name.startsWith("noted ")) next = next.with(name, 0);
            if (card != null) next = next.with("noted " + card, 1);
            return next.with("noted", card == null ? 0 : 1).with("noted_mv", c == null ? 0 : c.manaCost().manaValue()).with("aura", c != null && c.subtypes().contains("Aura") ? 1 : 0);
        });
    }

    /** Puts a copy of a spell right below the top of the stack. Its characteristics are those of a token that only exists there. */
    private static GameState copySpell(GameState state, StackObject original, PlayerId controller, Set<String> colors) {
        CardDefinition printed = TextChange.original(state, Amounts.source(original));
        // The key of the chosen effect, as it was before the text was changed.
        List<String> changed = SpellAbility.keys(Effects.definition(state, Amounts.source(original)).abilities());
        String mode = original.abilityKey() == null ? null : SpellAbility.keys(printed.abilities()).get(changed.indexOf(original.abilityKey()));
        CardDefinition copied = colors == null || colors.equals(printed.colors()) ? printed : new CardDefinition(id(colors + " copy of " + printed.oracleId()), printed.name(), printed.manaCost(),
                printed.typeLine(), printed.oracleText(), colors, printed.power(), printed.toughness(), printed.abilities());
        CardInstance card = new CardInstance(UUID.randomUUID(), copied.oracleId(), controller, controller, Zone.STACK, false, 0,
                Map.of(Effects.COPY_OF + Effects.origin(state, original).instanceId(), 1), 0, null, 0, true);
        Map<String, Integer> paid = new HashMap<>();
        original.memory().numbers().forEach((name, number) -> { if (name.startsWith("paid_")) paid.put(name, number); });
        StackObject copy = new StackObject(UUID.randomUUID(), StackObjectKind.SPELL_COPY, controller, null, card.instanceId(), mode, original.targets(),
                original.objectId(), null, original.chosenX(), new Memory(paid, List.of(), null, null));
        List<StackObject> stack = new ArrayList<>(state.stack());
        stack.add(stack.size() - 1, copy);
        return state.withSpellCopy(copied, card, stack);
    }

    private static GameState withBlocks(GameState state, Map<CardObjectReference, List<CardObjectReference>> changed, List<EngineEvent> events) {
        Map<CardObjectReference, List<CardObjectReference>> blocks = new HashMap<>(state.combat().blocks());
        blocks.putAll(changed);
        PlayerId defender = Effects.opponentOf(state, state.activePlayerId());
        changed.forEach((blocker, attackers) -> attackers.forEach(attacker ->
                events.add(EngineEvent.aimed(EventType.BLOCKER_DECLARED, defender.value(), blocker.instanceId(), attacker.instanceId()))));
        return state.withCombat(state.combat().withBlocks(blocks));
    }

    private static GameState attach(GameState state, UUID aura, UUID host) {
        return Zones.withCard(state, state.cardInstances().get(aura).attachTo(Effects.reference(state, host), state.revision() + 1));
    }

    private static List<CardInstance> attachedTo(GameState state, UUID host) {
        return state.cardInstances().values().stream().filter(card -> card.zone() == Zone.BATTLEFIELD && state.cardInstances().get(host).matches(card.attachedTo()))
                .sorted(Comparator.comparing(CardInstance::instanceId)).toList();
    }

    private static GameState exchange(GameState state, DerivedGameState derived, UUID one, UUID two) {
        PlayerId first = derived.characteristics(one).controllerId(), second = derived.characteristics(two).controllerId();
        return first.equals(second) ? state : Control.gain(Control.gain(state, one, second, null, "forever"), two, first, null, "forever");
    }

    private boolean destroysLand(GameState state, DerivedGameState derived, StackObject spell, PlayerId you) {
        Set<SpellAbility.Operation> destroying = Set.of(SpellAbility.Operation.DESTROY, SpellAbility.Operation.DESTROY_ALL, SpellAbility.Operation.BURY,
                SpellAbility.Operation.BURY_ALL, SpellAbility.Operation.COUNTER_OR_DESTROY);
        return Effects.steps(state, spell).stream().filter(step -> destroying.contains(step.operation())).flatMap(step -> effects.who(state, derived, spell, step).stream())
                .map(derived::characteristics).anyMatch(c -> c != null && c.isLand() && c.controllerId().equals(you));
    }

    // Exile with a memory. A new object with the same card is not linked to what the old one exiled.

    private static String link(StackObject object) { return "note:held_by=" + object.source().object().instanceId() + "#" + object.source().object().zoneChangeCount(); }

    private static List<UUID> linked(GameState state, StackObject object) {
        return state.cardInstances().values().stream().filter(card -> card.zone() == Zone.EXILE && card.counters(link(object)) > 0).map(CardInstance::instanceId).sorted().toList();
    }

    private static GameState moveLinked(GameState state, StackObject object, Zone destination) {
        GameState next = state;
        for (UUID id : linked(state, object)) next = Zones.move(next, id, destination, null, next.stack());
        return next;
    }

    private static GameState exile(GameState state, UUID card, Map<String, Integer> notes) {
        GameState next = Zones.move(state, card, Zone.EXILE, null, state.stack());
        CardInstance exiled = next.cardInstances().get(card);
        for (var note : notes.entrySet()) exiled = exiled.withCounters(note.getKey(), note.getValue());
        return Zones.withCard(next, exiled);
    }

    private static final String WAS = "note:was ", ON = "note:was_on=";

    private static GameState closeCoffin(GameState state, StackObject object, UUID creature) {
        Map<String, Integer> notes = new HashMap<>(Map.of(link(object), 1));
        state.cardInstances().get(creature).counters().forEach((kind, count) -> { if (!kind.startsWith("note")) notes.put(WAS + kind, count); });
        GameState next = state;
        for (CardInstance aura : attachedTo(state, creature)) next = exile(next, aura.instanceId(), Map.of(link(object), 1, ON + creature, 1));
        return exile(next, creature, notes);
    }

    private static GameState openCoffin(GameState state, StackObject object) {
        GameState next = state;
        List<UUID> cards = linked(state, object);
        for (UUID id : cards) {
            CardInstance exiled = state.cardInstances().get(id);
            if (exiled.counters().keySet().stream().anyMatch(kind -> kind.startsWith(ON))) continue;
            next = Effects.enter(next, id, exiled.ownerId());
            CardInstance returned = next.cardInstances().get(id);
            if (returned.zone() != Zone.BATTLEFIELD) continue;
            returned = returned.withTapped(true);
            for (var note : exiled.counters().entrySet()) {
                if (!note.getKey().startsWith(WAS)) continue;
                String kind = note.getKey().substring(WAS.length());
                returned = returned.withCounters(kind, returned.counters(kind) + note.getValue());
            }
            next = Zones.withCard(next, returned);
            for (UUID aura : cards) {
                if (state.cardInstances().get(aura).counters(ON + id) == 0) continue;
                next = Effects.enter(next, aura, state.cardInstances().get(aura).ownerId());
                next = attach(next, aura, id);
            }
        }
        return next;
    }

    // Phasing (CR 702.26). The card is kept in exile, but nothing sees it leave or enter, and it is the same object afterwards.

    private static final String CONTROLLER = "note:phase_controller=", TAPPED = "note:phase_tapped", TIME = "note:phase_time", HOST = "note:phase_host=";
    /** On what phases in again by itself before its controller untaps, and what was attached to it. */
    private static final String UNTIL_UNTAP = "note:phase_until_untap";
    /** Vision Charm. */
    static final String PHASE_OUT_ARTIFACT = "phase_out_artifact";

    /** @param link the note that says when it comes back */
    private static GameState phaseOut(GameState state, String link, UUID permanent) {
        List<CardInstance> all = new ArrayList<>(attachedTo(state, permanent));
        all.add(state.cardInstances().get(permanent));
        GameState next = state;
        for (CardInstance card : all) {
            Map<String, Integer> counters = new HashMap<>(card.counters());
            counters.put(StateBasedActionEngine.PHASED, 1);
            counters.put(link, 1);
            counters.put(CONTROLLER + card.controllerId().value(), 1);
            counters.put(TIME, (int) card.battlefieldTimestamp());
            if (card.tapped()) counters.put(TAPPED, 1);
            if (card.attachedTo() != null) counters.put(HOST + card.attachedTo().instanceId() + "#" + card.attachedTo().zoneChangeCount(), 1);
            next = Zones.move(next, card.instanceId(), Zone.EXILE, null, next.stack());
            next = Zones.withCard(next, new CardInstance(card.instanceId(), card.cardDefinitionId(), card.ownerId(), card.ownerId(), Zone.EXILE, false, 0, counters,
                    card.zoneChangeCount(), null, 0, card.token(), card.ownDefinitionId()));
        }
        return next;
    }

    /** Oubliette: only the creature that was the target is tapped. */
    private static GameState phaseIn(GameState state, StackObject object) { return phaseIn(state, linked(state, object), link(object), true); }

    /** The first thing in the untap step (CR 502.1): what the active player controlled when it phased out comes back, with the Auras on it. */
    static GameState phaseInBeforeUntap(GameState state) {
        List<CardInstance> all = state.cardInstances().values().stream().filter(card -> card.zone() == Zone.EXILE && card.counters(UNTIL_UNTAP) > 0)
                .sorted(Comparator.comparing(CardInstance::instanceId)).toList();
        if (all.isEmpty()) return state;
        List<UUID> back = new ArrayList<>(all.stream().filter(card -> StaticEffects.note(card, HOST).isEmpty()
                && StaticEffects.note(card, CONTROLLER).equals(state.activePlayerId().value().toString())).map(CardInstance::instanceId).toList());
        back.addAll(all.stream().filter(card -> !StaticEffects.note(card, HOST).isEmpty() && back.contains(UUID.fromString(StaticEffects.note(card, HOST).split("#")[0])))
                .map(CardInstance::instanceId).toList());
        return phaseIn(state, back, UNTIL_UNTAP, false);
    }

    private static GameState phaseIn(GameState state, List<UUID> cards, String link, boolean taps) {
        GameState next = state;
        for (UUID id : cards) {
            CardInstance card = state.cardInstances().get(id);
            if (card.counters(StateBasedActionEngine.PHASED) == 0) continue;
            PlayerId controller = new PlayerId(UUID.fromString(StaticEffects.note(card, CONTROLLER)));
            String host = StaticEffects.note(card, HOST);
            Map<String, Integer> counters = new HashMap<>(card.counters());
            counters.keySet().removeIf(kind -> kind.startsWith("note:phase") || kind.equals(link));
            counters.put(TriggeredAbilities.PHASED_IN, 1);
            next = Zones.move(next, id, Zone.BATTLEFIELD, controller, next.stack());
            next = Zones.withCard(next, new CardInstance(id, card.cardDefinitionId(), card.ownerId(), controller, Zone.BATTLEFIELD, taps && host.isEmpty() || card.counters(TAPPED) > 0, 0, counters,
                    card.zoneChangeCount(), host.isEmpty() ? null : new CardObjectReference(UUID.fromString(host.split("#")[0]), Long.parseLong(host.split("#")[1])),
                    Math.max(0, card.counters(TIME)), card.token(), card.ownDefinitionId()));
        }
        return next;
    }
}
