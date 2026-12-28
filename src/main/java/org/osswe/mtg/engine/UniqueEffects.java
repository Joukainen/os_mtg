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
                // Each player gains or loses what it takes, and Lich changes such a gain like any other (CR 701.12c).
                int change = two.lifeTotal() - one.lifeTotal();
                PlayerState losing = change > 0 ? two : one;
                yield effects.gainLife(Zones.withPlayer(state, losing.withLifeTotal(losing.lifeTotal() - Math.abs(change))), derived,
                        change > 0 ? one.id() : two.id(), Math.abs(change), events);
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
        if (effect.equals("one_of_each") || effect.equals("advocate")) {
            if (!goTogether(effect, state, derived, you, chosen)) throw new GameRuleViolation("These targets do not fit together");
            return;
        }
        if (effect.equals("weld")) {
            if (welded(state, chosen) == null) throw new GameRuleViolation("These targets do not fit together");
            return;
        }
        if (!Set.of("glyph_of_delusion", "gauntlets").contains(effect)) return;
        List<DerivedCharacteristics> both = chosen.stream().map(derived::characteristics).filter(Objects::nonNull).toList();
        boolean fits = both.size() == 2 && chosen.stream().distinct().count() == 2 && (effect.equals("gauntlets") ? exchangeable(both.get(0), both.get(1), you) || exchangeable(both.get(1), both.get(0), you)
                : blockedByWall(state, derived, chosen.get(0), chosen.get(1)) || blockedByWall(state, derived, chosen.get(1), chosen.get(0)));
        if (!fits) throw new GameRuleViolation("These targets do not fit together");
    }

    /** The types that Decimate has one target of each of. */
    private static final List<String> EACH = List.of("Artifact", "Creature", "Enchantment", "Land");

    /** Whether a step has several targets that are not all described in the same way. */
    static boolean mixesTargets(SpellAbility step) { return step.operation() == SpellAbility.Operation.UNIQUE && Set.of("one_of_each", "advocate").contains(step.amount()); }

    private static boolean goTogether(String effect, GameState state, DerivedGameState derived, PlayerId you, List<UUID> chosen) {
        if (chosen.size() > 4 || chosen.stream().anyMatch(id -> !state.cardInstances().containsKey(id))) return false;
        if (effect.equals("advocate")) return chosen.size() == 4 && chosen.stream().filter(id -> state.cardInstances().get(id).ownerId().equals(you)).count() == 1;
        return isOneOfEach(chosen.stream().map(id -> derived.characteristics(id).cardTypes()).toList(), 0, new HashSet<>());
    }

    /** Whether the four instances of the word "target" can be these permanents. The same one can be chosen for two of them (CR 601.2c). */
    private static boolean isOneOfEach(List<Set<String>> types, int from, Set<Integer> used) {
        if (from == EACH.size()) return used.size() == types.size();
        for (int i = 0; i < types.size(); i++) {
            if (!types.get(i).contains(EACH.get(from))) continue;
            Set<Integer> now = new HashSet<>(used);
            now.add(i);
            if (isOneOfEach(types, from + 1, now)) return true;
        }
        return false;
    }

    /** Targets that go together, of this number; empty if there are none. Only some of those that are alike are tried. */
    static List<UUID> together(SpellAbility step, GameState state, DerivedGameState derived, PlayerId you, List<UUID> targets, int size) {
        Map<Object, List<UUID>> alike = new LinkedHashMap<>();
        for (UUID id : targets) {
            Object kind = step.amount().equals("advocate") ? state.cardInstances().get(id).ownerId() : derived.characteristics(id).cardTypes();
            List<UUID> same = alike.computeIfAbsent(kind, key -> new ArrayList<>());
            if (same.size() < 4) same.add(id);
        }
        return together(step.amount(), state, derived, you, alike.values().stream().flatMap(List::stream).toList(), 0, size, List.of());
    }

    private static List<UUID> together(String effect, GameState state, DerivedGameState derived, PlayerId you, List<UUID> targets, int from, int size, List<UUID> chosen) {
        if (chosen.size() == size) return goTogether(effect, state, derived, you, chosen) ? chosen : List.of();
        for (int i = from; i < targets.size(); i++) {
            List<UUID> more = new ArrayList<>(chosen);
            more.add(targets.get(i));
            List<UUID> found = together(effect, state, derived, you, targets, i + 1, size, more);
            if (!found.isEmpty()) return found;
        }
        return List.of();
    }

    /** What an Aura that is not cast can be put on. */
    static List<UUID> hosts(GameState state, DerivedGameState derived, UUID aura) {
        if (state.cardDefinitions().get(state.cardInstances().get(aura).cardDefinitionId()).oracleText().startsWith("Enchant creature card in a graveyard")) {
            return state.players().values().stream().flatMap(player -> player.graveyard().stream()).filter(id -> derived.characteristics(id).isCreature()).toList();
        }
        return Targets.all("permanent enchantable_by_this", state.cardInstances().get(aura).controllerId(), aura, state, derived).stream().map(CardObjectReference::instanceId).sorted().toList();
    }

    /** Puts cards onto the battlefield together, so that an Aura cannot be put on another one of them. */
    private GameState enterTogether(GameState state, List<UUID> cards, PlayerId you) {
        DerivedGameState derived = project.apply(state);
        GameState next = state;
        for (UUID id : cards) next = SpellEngine.isAura(Effects.definition(state, id)) ? Effects.enterAttached(next, id, you, hosts(state, derived, id)) : Effects.enter(next, id, you);
        return next;
    }

    /** Animate Dead and those like it: the creature enters, and the enchantment is attached to it. */
    private static GameState animate(GameState state, UUID source, UUID body, PlayerId you, boolean tapped) {
        GameState next = Effects.enter(state, body, you);
        if (tapped) next = Zones.withCard(next, next.cardInstances().get(body).withTapped(true));
        return Zones.withCard(next, next.cardInstances().get(source).attachTo(Effects.reference(next, body)).withCounters(StateBasedActionEngine.ANIMATED, 1));
    }

    /** Goblin Welder: the artifact on the battlefield, and after it the card in the graveyard of the player who controls that artifact; null if they are something else. */
    private static List<UUID> welded(GameState state, List<UUID> chosen) {
        if (chosen.size() != 2) return null;
        for (List<UUID> pair : List.of(chosen, chosen.reversed())) {
            CardInstance artifact = state.cardInstances().get(pair.get(0));
            if (artifact != null && artifact.zone() == Zone.BATTLEFIELD && state.players().get(artifact.controllerId()).graveyard().contains(pair.get(1))) return pair;
        }
        return null;
    }

    /** Fact or Fiction: what is in the pile that the opponent made, and what is not. */
    static List<String> piles(GameState state, StackObject object) {
        List<UUID> chosen = object.memory().chosen(), rest = new ArrayList<>(Effects.held(object, "held "));
        rest.removeAll(chosen);
        return List.of("First pile: " + names(state, chosen), "Second pile: " + names(state, rest));
    }

    private static String names(GameState state, List<UUID> cards) {
        return cards.isEmpty() ? "nothing" : cards.stream().map(id -> Effects.definition(state, id).name()).sorted().collect(java.util.stream.Collectors.joining(", "));
    }

    private static boolean exchangeable(DerivedCharacteristics mine, DerivedCharacteristics other, PlayerId you) {
        return mine.controllerId().equals(you) && !other.controllerId().equals(you)
                && Set.of("Artifact", "Creature", "Land").stream().anyMatch(type -> mine.cardTypes().contains(type) && other.cardTypes().contains(type));
    }

    private static boolean blockedByWall(GameState state, DerivedGameState derived, UUID wall, UUID attacker) {
        return derived.characteristics(wall).subtypes().contains("Wall") && state.scheduled().facts("blocked").stream()
                .anyMatch(fact -> attacker.equals(fact.target()) && fact.card().instanceId().equals(wall));
    }

    /** How much damage an effect divides as the player chooses among its targets; 0 for all other effects. */
    static int divided(String effect) { return effect.equals("divide_four") ? 4 : effect.equals("divide_three") ? 3 : effect.equals("divide_two") ? 2 : 0; }

    /** Fire Covenant: "pay X life", and the player divides X damage. A target is named once for each damage, so X is the number of names. */
    static boolean dividesLife(SpellAbility step) { return step != null && step.operation() == SpellAbility.Operation.UNIQUE && step.amount().equals("divide_life"); }

    /** Pyrotechnics: one target for each of the 4 damage. With fewer names than that, the damage is spread evenly. */
    static List<UUID> divide(List<UUID> chosen, int damage) {
        if (chosen.size() > damage) throw new GameRuleViolation("There can be at most " + damage + " targets");
        List<UUID> each = new ArrayList<>(chosen);
        for (int i = 0; each.size() < damage; i++) each.add(chosen.get(i % chosen.size()));
        return each;
    }

    // The rest

    private GameState choices(GameState state, DerivedGameState derived, StackObject object, SpellAbility step, List<UUID> about, List<EngineEvent> events) {
        PlayerId you = object.controllerId(), opponent = Effects.opponentOf(state, you);
        UUID source = Amounts.source(object), first = about.isEmpty() ? null : about.getFirst(), noted = Effects.noted(object);
        List<UUID> chosen = object.memory().chosen();
        boolean present = object.source() != null && state.cardInstances().get(source) != null && state.cardInstances().get(source).matches(object.source().object());
        if (step.amount().startsWith(REVEAL_FOUR)) return revealFour(state, derived, you, step.amount().substring(REVEAL_FOUR.length()), events);
        return switch (name(step)) {
            // Shahrazad. RulesSequencer starts the subgame.
            case "subgame" -> state.withScheduled(state.scheduled().pause(Scheduled.PauseReason.SUBGAME, you, 0));

            // Word of Command
            case "madness_look" -> Madness.look(state, derived, object);
            case "madness_aim" -> Madness.aim(state, object);
            case "madness_cast" -> Madness.play(state, derived, object, events);
            case "madness_end" -> Madness.end(state, object);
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
            // Fact or Fiction
            case "reveal_five" -> {
                List<UUID> library = state.players().get(you).library(), top = library.subList(0, Math.min(library.size(), 5));
                top.forEach(id -> events.add(EngineEvent.of(EventType.CARD_REVEALED, you.value(), id)));
                yield Effects.remember(state, memory -> {
                    Memory all = memory.withChosen(top);
                    for (UUID id : top) all = all.with("held " + id, 1);
                    return all;
                });
            }
            case "take_pile" -> {
                List<UUID> pile = object.memory().numbers().getOrDefault("option", 0) == 0 ? chosen
                        : Effects.held(object, "held ").stream().filter(id -> !chosen.contains(id)).toList();
                GameState next = state;
                for (UUID id : Effects.held(object, "held ")) next = Zones.move(next, id, pile.contains(id) ? Zone.HAND : Zone.GRAVEYARD, null, next.stack());
                yield next;
            }
            // Entomb and Buried Alive
            case "to_graveyard" -> {
                GameState next = state;
                for (UUID id : about) next = Zones.move(next, id, Zone.GRAVEYARD, null, next.stack());
                yield next;
            }
            // Cabal Therapy
            case "discard_named" -> {
                if (first == null) yield state;
                PlayerId player = new PlayerId(first);
                List<UUID> hand = state.players().get(player).hand();
                hand.forEach(id -> events.add(EngineEvent.of(EventType.CARD_REVEALED, first, id)));
                yield effects.discard(state, player, hand.stream().filter(id -> derived.characteristics(id).name().equals(named(state, object))).toList(), events);
            }
            // Predict
            case "mill_named" -> {
                List<UUID> library = first == null ? List.of() : state.players().get(new PlayerId(first)).library();
                if (library.isEmpty()) yield Effects.remember(state, memory -> memory.with("yes", 0));
                boolean found = derived.characteristics(library.getFirst()).name().equals(named(state, object));
                yield Effects.remember(Zones.move(state, library.getFirst(), Zone.GRAVEYARD, null, state.stack()), memory -> memory.with("yes", found ? 1 : 0));
            }
            // Divining Witch
            case "divine" -> {
                List<UUID> library = List.copyOf(state.players().get(you).library());
                GameState next = state;
                for (int i = 0; i < library.size(); i++) {
                    if (i >= 6) events.add(EngineEvent.of(EventType.CARD_REVEALED, you.value(), library.get(i)));
                    boolean found = i >= 6 && derived.characteristics(library.get(i)).name().equals(named(state, object));
                    next = Zones.move(next, library.get(i), found ? Zone.HAND : Zone.EXILE, null, next.stack());
                    if (found) break;
                }
                yield next;
            }
            // Grindstone
            case "grind" -> {
                GameState next = state;
                while (first != null) {
                    List<UUID> library = next.players().get(new PlayerId(first)).library(), two = List.copyOf(library.subList(0, Math.min(2, library.size())));
                    for (UUID id : two) next = Zones.move(next, id, Zone.GRAVEYARD, null, next.stack());
                    if (two.size() < 2 || Collections.disjoint(derived.characteristics(two.get(0)).colors(), derived.characteristics(two.get(1)).colors())) break;
                }
                yield next;
            }
            // Exhume: what each player has chosen enters at the same time.
            case "keep_chosen" -> Effects.remember(state, memory -> {
                Memory all = memory;
                for (UUID id : chosen) all = all.with("kept " + id, 1);
                return all;
            });
            case "kept_enter" -> {
                GameState next = state;
                for (UUID id : Effects.held(object, "kept ")) next = Effects.enter(next, id, state.cardInstances().get(id).ownerId());
                yield next;
            }
            case "living_death" -> {
                List<UUID> dead = state.players().values().stream().flatMap(player -> player.graveyard().stream()).filter(id -> derived.characteristics(id).isCreature()).sorted().toList();
                List<UUID> alive = state.players().values().stream().flatMap(player -> player.battlefield().stream()).filter(id -> derived.characteristics(id).isCreature()).sorted().toList();
                GameState next = state;
                for (UUID id : dead) next = Zones.move(next, id, Zone.EXILE, null, next.stack());
                for (UUID id : alive) next = Effects.sacrifice(next, derived, id);
                for (UUID id : dead) next = Effects.enter(next, id, state.cardInstances().get(id).ownerId());
                yield next;
            }
            // Shallow Grave and Corpse Dance
            case "top_creature" -> {
                UUID top = state.players().get(you).graveyard().reversed().stream().filter(id -> derived.characteristics(id).isCreature()).findFirst().orElse(null);
                yield Effects.remember(state, memory -> memory.withChosen(top == null ? List.of() : List.of(top)).with("chosen", top == null ? 0 : 1));
            }
            case "weld" -> {
                List<UUID> pair = welded(state, about);
                if (pair == null) yield state;
                yield Effects.enter(Effects.sacrifice(state, derived, pair.get(0)), pair.get(1), state.cardInstances().get(pair.get(0)).controllerId());
            }
            // Gamekeeper: only if the card really was exiled.
            case "until_creature" -> {
                if (state.cardInstances().get(source).zone() != Zone.EXILE) yield state;
                GameState next = state;
                for (UUID id : List.copyOf(state.players().get(you).library())) {
                    events.add(EngineEvent.of(EventType.CARD_REVEALED, you.value(), id));
                    boolean creature = derived.characteristics(id).isCreature();
                    next = creature ? Effects.enter(next, id, you) : Zones.move(next, id, Zone.GRAVEYARD, null, next.stack());
                    if (creature) break;
                }
                yield next;
            }
            // Scroll Rack
            case "rack" -> {
                GameState next = state;
                for (UUID id : chosen) next = exile(next, id, Map.of("note:face_down", 1));
                List<UUID> library = next.players().get(you).library();
                for (UUID id : List.copyOf(library.subList(0, Math.min(chosen.size(), library.size())))) next = Zones.move(next, id, Zone.HAND, null, next.stack());
                yield next;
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
            case "phase_out" -> first == null || !present ? state : phaseOut(state, object, first);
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
            case "animate", "animate_tapped" -> {
                CardObjectReference body = present ? state.cardInstances().get(source).attachedTo() : null;
                if (body == null || !state.cardInstances().get(body.instanceId()).matches(body) || state.cardInstances().get(body.instanceId()).zone() != Zone.GRAVEYARD) yield state;
                yield animate(state, source, body.instanceId(), you, step.amount().equals("animate_tapped"));
            }
            // Necromancy becomes an Aura as it does this.
            case "necromancy" -> first == null || !present ? state : animate(state, source, first, you, false);
            // Diabolic Servitude remembers its creature.
            case "serve" -> {
                if (first == null) yield state;
                GameState next = Effects.enter(state, first, you);
                yield !present ? next : Zones.withCard(next, next.cardInstances().get(first).withCounters("note:created_by=" + source, 1));
            }
            case "served_exiled" -> {
                GameState next = state;
                for (CardObjectReference one : Targets.all("creature created_by_this", you, source, state, derived)) next = Zones.move(next, one.instanceId(), Zone.EXILE, null, next.stack());
                yield next;
            }
            // Iridescent Drake
            case "aura_here" -> {
                if (first == null || !present || !hosts(state, derived, first).contains(source)) yield state;
                yield attach(Effects.entered(Zones.move(state, first, Zone.BATTLEFIELD, you, state.stack()), first, you), first, source);
            }
            case "replenish" -> enterTogether(state, state.players().get(you).graveyard().stream().filter(id -> derived.characteristics(id).cardTypes().contains("Enchantment")).toList(), you);
            // Cleansing Meditation, with threshold
            case "cleanse" -> {
                List<UUID> enchantments = Targets.all("enchantment", you, source, state, derived).stream().map(CardObjectReference::instanceId).sorted().toList();
                boolean threshold = state.players().get(you).graveyard().size() >= 7;
                GameState next = state;
                for (UUID id : enchantments) next = Destruction.destroy(next, derived, id);
                List<UUID> mine = new ArrayList<>(next.players().get(you).graveyard());
                mine.retainAll(enchantments);
                yield threshold ? enterTogether(next, mine, you) : next;
            }
            case "one_of_each" -> {
                GameState next = state;
                for (UUID id : about) next = Destruction.destroy(next, derived, id);
                yield next;
            }
            // Pulsemage Advocate
            case "advocate" -> {
                GameState next = state;
                for (UUID id : about) next = state.cardInstances().get(id).ownerId().equals(you) ? Effects.enter(next, id, you) : Zones.move(next, id, Zone.HAND, null, next.stack());
                yield next;
            }
            // Astral Slide: the card that the target became in exile, if it is still there.
            case "slide_back" -> {
                GameState next = state;
                for (TargetReference target : object.targets()) {
                    CardInstance card = state.cardInstances().get(target.targetId());
                    if (card != null && card.zone() == Zone.EXILE && target.expectedZoneChangeCount() != null
                            && card.zoneChangeCount() == target.expectedZoneChangeCount() + 1) next = Effects.enter(next, card.instanceId(), card.ownerId());
                }
                yield next;
            }
            case "exiled_this" -> Effects.remember(state, memory -> memory.with("go", state.cardInstances().get(source).zone() == Zone.EXILE ? memory.numbers().getOrDefault("go", 0) : 0));
            // Phyrexian Processor
            case "keep_number" -> !present ? state : Zones.withCard(state, state.cardInstances().get(source).withCounters("note:paid", object.memory().numbers().getOrDefault("number", 0)));
            case "minion" -> {
                CardInstance seen = present ? state.cardInstances().get(source) : state.scheduled().lastSeen(source) == null ? null : state.scheduled().lastSeen(source).card();
                Set<UUID> before = state.cardInstances().keySet();
                GameState next = Effects.createToken(state, "Phyrexian Minion", you, object);
                List<UUID> token = next.cardInstances().keySet().stream().filter(id -> !before.contains(id)).toList();
                yield Effects.remember(next, memory -> memory.withChosen(token).with("worth", seen == null ? 0 : seen.counters("note:paid")));
            }
            // Teferi's Response
            case "response" -> {
                StackObject countered = first == null ? null : state.stack().stream().filter(one -> one.objectId().equals(first)).findFirst().orElse(null);
                if (countered == null) yield state;
                GameState next = Effects.counter(state, countered, events);
                boolean ability = countered.kind() == StackObjectKind.ACTIVATED_ABILITY || countered.kind() == StackObjectKind.TRIGGERED_ABILITY;
                CardInstance permanent = !ability || countered.source() == null ? null : next.cardInstances().get(countered.source().object().instanceId());
                yield permanent == null || permanent.zone() != Zone.BATTLEFIELD || !permanent.matches(countered.source().object()) ? next : Destruction.destroy(next, derived, permanent.instanceId());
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
            case "divide_four", "divide_three", "divide_two", "divide_life" -> {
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
                GameState next = Effects.enterDecided(state, noted, state.cardInstances().get(noted).ownerId());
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
                int able = SpellEngine.canPayLife(state.players().get(new PlayerId(first)), price) ? 1 : 0;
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

    /** The card name that was chosen. */
    private static String named(GameState state, StackObject object) { return GameSetup.pool(state).names().get(object.memory().numbers().getOrDefault("option", 0)); }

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
                next = Effects.enterDecided(next, aura, state.cardInstances().get(aura).ownerId());
                next = attach(next, aura, id);
            }
        }
        return next;
    }

    // Phasing (CR 702.26). The card is kept in exile, but nothing sees it leave or enter, and it is the same object afterwards.

    private static final String CONTROLLER = "note:phase_controller=", TAPPED = "note:phase_tapped", TIME = "note:phase_time", HOST = "note:phase_host=";

    private static GameState phaseOut(GameState state, StackObject object, UUID creature) {
        List<CardInstance> all = new ArrayList<>(attachedTo(state, creature));
        all.add(state.cardInstances().get(creature));
        GameState next = state;
        for (CardInstance card : all) {
            Map<String, Integer> counters = new HashMap<>(card.counters());
            counters.put(StateBasedActionEngine.PHASED, 1);
            counters.put(link(object), 1);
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

    private static GameState phaseIn(GameState state, StackObject object) {
        GameState next = state;
        for (UUID id : linked(state, object)) {
            CardInstance card = state.cardInstances().get(id);
            if (card.counters(StateBasedActionEngine.PHASED) == 0) continue;
            PlayerId controller = new PlayerId(UUID.fromString(StaticEffects.note(card, CONTROLLER)));
            String host = StaticEffects.note(card, HOST);
            Map<String, Integer> counters = new HashMap<>(card.counters());
            counters.keySet().removeIf(kind -> kind.startsWith("note:phase") || kind.equals(link(object)));
            counters.put(TriggeredAbilities.PHASED_IN, 1);
            next = Zones.move(next, id, Zone.BATTLEFIELD, controller, next.stack());
            // Only the creature that was the target is tapped.
            next = Zones.withCard(next, new CardInstance(id, card.cardDefinitionId(), card.ownerId(), controller, Zone.BATTLEFIELD, host.isEmpty() || card.counters(TAPPED) > 0, 0, counters,
                    card.zoneChangeCount(), host.isEmpty() ? null : new CardObjectReference(UUID.fromString(host.split("#")[0]), Long.parseLong(host.split("#")[1])),
                    Math.max(0, card.counters(TIME)), card.token(), card.ownDefinitionId()));
        }
        return next;
    }
}
