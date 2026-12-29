package org.osswe.mtg.network;

import org.osswe.mtg.engine.LegalChoices.ActionKind;
import org.osswe.mtg.engine.LegalChoices.DamageDivision;
import org.osswe.mtg.engine.LegalChoices.LegalAction;
import org.osswe.mtg.network.GameView.CardView;
import org.osswe.mtg.network.GameView.DecisionView;
import org.osswe.mtg.network.GameView.PlayerInfo;
import org.osswe.mtg.network.GameView.StackView;
import org.osswe.mtg.network.PlayerDecision.Action;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Finds a sensible decision from what a player sees. It gets the same {@link GameView} as a client and nothing else, so it cannot
 * know hidden cards. It judges cards by simple rules of thumb and their rules text, and leaves it to the server to refuse what is not legal.
 */
final class RobotPlayer {
    /** After this many things in one turn it only passes, so that it can never keep a turn going forever. */
    private static final int MOST_ACTIONS = 25;
    private static final int FEW_CARDS = 3;
    /** Mana Vault: what it costs to untap, and what it makes. */
    private static final int COST_OF_UNTAPPING = 4, MANA_OF_VAULT = 3;
    /** From here on, it always pays to untap what hurts it, and from {@code LAST_LIFE} on, it only taps it when it can pay the next time. */
    private static final int LOW_LIFE = 10, LAST_LIFE = 5;
    private static final Pattern HURTS_WHILE_TAPPED = Pattern.compile("if this \\w+ is tapped, it deals \\d+ damage to you");

    private static final Pattern DAMAGE = Pattern.compile("deals (\\d+|x) damage(?: divided as you choose among| to) (?:any |up to |one |target|each of)");
    private static final Pattern HARMFUL = Pattern.compile("destroy (?:up to \\w+ )?target|deals (?:\\d+|x) damage (?:divided|to (?:any|target))|exile target|counter target"
            + "|target player discards|gain control of target|you control enchanted|return target [^.]* to its owner's hand|(?<!un)tap target|untap target attacking|enchanted \\w+ gets -"
            + "|enchanted \\w+ doesn't untap|enchanted \\w+ can't|target player loses|target opponent|target player owns");
    private static final Pattern FOR_ATTACKERS = Pattern.compile("target (?:attacking|blocking)");
    private static final Pattern COUNTERS = Pattern.compile("counter target");
    private static final Pattern OTHER_COST = Pattern.compile("^(?:Flashback|Buyback) |rather than pay this spell's mana cost");
    private static final Pattern DRAWS = Pattern.compile("^[^:]*\\{t}[^:]*: draw (?:a|two|three) cards?");
    private static final Pattern MAKES_TOKEN = Pattern.compile(": create ");

    final GameView view;
    final PlayerInfo me;
    final PlayerInfo opponent;
    private final RandomGenerator random;
    private final DeckAdvice advice;
    private final Map<UUID, CardView> known = new HashMap<>();

    RobotPlayer(GameView view, RandomGenerator random) { this(view, random, DeckAdvice.NONE); }

    RobotPlayer(GameView view, RandomGenerator random, DeckAdvice advice) {
        this.view = view;
        this.random = random;
        this.advice = advice;
        me = view.players().getFirst();
        opponent = view.players().getLast();
        for (PlayerInfo player : view.players()) {
            Stream.of(player.battlefield(), player.graveyard(), player.exile(), player.revealed()).flatMap(List::stream).forEach(card -> known.put(card.id(), card));
        }
        view.hand().forEach(card -> known.put(card.id(), card));
        if (view.decision() != null) view.decision().cards().forEach(card -> known.put(card.id(), card));
    }

    /**
     * @param refused what the server has refused since the view was made
     * @param acted   how many things the robot has done this turn
     */
    PlayerDecision decide(List<PlayerDecision> refused, int acted) {
        DecisionView asked = view.decision();
        if (asked.kind().equals("PRIORITY")) {
            return refused.size() >= 5 || acted >= MOST_ACTIONS ? of(Action.PASS)
                    : actions(asked).filter(action -> refused.stream().noneMatch(earlier -> sameThing(earlier, action))).findFirst().orElseGet(() -> of(Action.PASS));
        }
        if (refused.isEmpty()) return advice.corrected(this, asked, advice.pick(this, asked).map(RobotPlayer::chosen).orElseGet(() -> choose(asked)));
        return anything(asked);
    }

    /** Whether the opponent sees something happen, and should have time to follow it. */
    static boolean isVisible(PlayerDecision decision) {
        return switch (decision.action()) {
            case PLAY_LAND, CAST, USE_ABILITY, BLOCK, ASSIGN_DAMAGE -> true;
            case CHOOSE -> !decision.cards().isEmpty();
            default -> false;
        };
    }

    private static boolean sameThing(PlayerDecision one, PlayerDecision other) {
        return one.action() == other.action() && java.util.Objects.equals(one.cardId(), other.cardId()) && java.util.Objects.equals(one.ability(), other.ability());
    }

    // Priority

    /** What it wants to do now, the best first. */
    private Stream<PlayerDecision> actions(DecisionView asked) {
        boolean myMain = isMyMain();
        List<LegalAction> actions = asked.actions().stream().flatMap(action -> advice.allowed(this, action).stream()).flatMap(action -> withoutHarm(action).stream()).toList();
        Stream<PlayerDecision> lands = !myMain ? Stream.empty() : actions.stream().filter(action -> action.kind() == ActionKind.PLAY_LAND)
                .sorted(Comparator.comparingInt((LegalAction action) -> landWorth(known.get(action.cardId()))).reversed())
                .flatMap(action -> advised(action, () -> Optional.of(new Move(Action.PLAY_LAND, action.cardId()).decision())));
        Stream<PlayerDecision> spells = actions.stream().filter(action -> action.kind() == ActionKind.CAST)
                .sorted(Comparator.comparingInt((LegalAction action) -> castOrder(known.get(action.cardId()))).reversed())
                .flatMap(action -> advised(action, () -> cast(action, myMain)));
        Stream<PlayerDecision> abilities = actions.stream().filter(action -> action.kind() == ActionKind.USE_ABILITY).flatMap(action -> advised(action, () -> use(action, myMain)));
        return Stream.of(advice.first(this, actions), lands, spells, abilities).flatMap(each -> each);
    }

    /** Leaves out what would tap a Mana Vault that it cannot untap again before the damage is too much. The last points of damage are always worth it. */
    private Optional<LegalAction> withoutHarm(LegalAction action) {
        if (me.life() > LAST_LIFE || manaSources(false).mapToInt(RobotPlayer::manaOf).sum() >= COST_OF_UNTAPPING) return Optional.of(action);
        List<CardView> vaults = me.battlefield().stream().filter(card -> !card.tapped() && hurtsWhileTapped(card)).toList();
        if (vaults.isEmpty() || isLethal(action)) return Optional.of(action);
        if (vaults.stream().anyMatch(vault -> action.taps().contains(vault.id()))) return Optional.empty();
        if (action.maximumX() == null) return Optional.of(action);
        int x = action.maximumX() - MANA_OF_VAULT * vaults.size();
        return x < 1 ? Optional.empty() : Optional.of(new LegalAction(action.kind(), action.cardId(), action.targets(), x, action.mana(), action.sacrifice(), action.maximumTargets(),
                action.ability(), action.text(), action.minimumTargets(), action.taps(), action.divided(), action.changedCost()));
    }

    private boolean isLethal(LegalAction action) {
        CardView card = known.get(action.cardId());
        if (card == null || !action.targets().contains(opponent.id())) return false;
        Matcher damages = DAMAGE.matcher(textOf(action, card));
        if (!damages.find()) return false;
        return opponent.life() <= (damages.group(1).equals("x") ? action.maximumX() == null ? 0 : action.maximumX() : Integer.parseInt(damages.group(1)));
    }

    private static boolean hurtsWhileTapped(CardView card) { return HURTS_WHILE_TAPPED.matcher(lower(card)).find(); }

    /** What makes mana and stays on the table, without what hurts while it is tapped. */
    private Stream<CardView> manaSources(boolean untapped) {
        return me.battlefield().stream().filter(card -> isLand(card) && !colorsOf(card).isEmpty() || lower(card).contains("{t}: add"))
                .filter(card -> !hurtsWhileTapped(card) && !(isCreature(card) && card.summoningSick()) && !(untapped && card.tapped()));
    }

    private static int manaOf(CardView card) { return lower(card).contains("{t}: add {c}{c}") ? 2 : 1; }

    /**
     * How it answers when it may pay to untap Mana Vault in its upkeep. Paying takes four mana and gives three back, so it costs one mana
     * and spares one life each turn. It is left out while the life is high and a card in the hand needs that mana.
     */
    private List<UUID> untapping(DecisionView asked) {
        int mana = manaSources(true).mapToInt(RobotPlayer::manaOf).sum() + pooled();
        if (mana < COST_OF_UNTAPPING) return List.of();
        int more = view.hand().stream().anyMatch(RobotPlayer::isLand) ? 1 : 0, after = mana - COST_OF_UNTAPPING + MANA_OF_VAULT;
        boolean needsIt = view.hand().stream().filter(card -> !isLand(card)).anyMatch(card -> manaValue(card) <= mana + more
                && (manaValue(card) > after + more || coloredMana(card) > mana - COST_OF_UNTAPPING + more));
        if (me.life() > LOW_LIFE && needsIt) return List.of();
        // Colorless mana first, and what hurts or is used up only when nothing else is left.
        return asked.options().stream().min(Comparator.comparingInt((UUID id) -> {
            CardView source = known.get(id);
            return source == null || hurtsWhileTapped(source) ? 0 : lower(source).contains("damage to you") ? 20 : isLand(source) ? 1 + colorsOf(source).size() : 1;
        })).map(List::of).orElse(List.of());
    }

    private int pooled() { return me.mana().white() + me.mana().blue() + me.mana().black() + me.mana().red() + me.mana().green() + me.mana().colorless(); }

    private static int coloredMana(CardView card) { return card.manaCost() == null ? 0 : (int) card.manaCost().chars().filter(symbol -> "WUBRG".indexOf(symbol) >= 0).count(); }

    private Stream<PlayerDecision> advised(LegalAction action, Supplier<Optional<PlayerDecision>> usual) {
        CardView card = known.get(action.cardId());
        return (card == null ? usual.get() : advice.choose(this, action, card, usual)).stream();
    }

    boolean isMyTurn() { return view.activePlayer().equals(view.you()); }

    boolean isMyMain() { return isMyTurn() && view.step().name().contains("MAIN") && view.stack().isEmpty(); }

    /** Lands of a new color first, and those that do something else later. */
    private int landWorth(CardView land) {
        if (land == null) return 0;
        Set<String> had = new HashSet<>();
        for (CardView own : me.battlefield()) if (isLand(own)) had.addAll(colorsOf(own));
        List<String> colors = colorsOf(land);
        return 3 * (int) colors.stream().filter(color -> !had.contains(color)).count() + (colors.isEmpty() ? 0 : 1);
    }

    static List<String> colorsOf(CardView land) {
        List<String> colors = new ArrayList<>();
        String text = land.typeLine() + " " + land.rulesText();
        Map.of("Plains", "{W}", "Island", "{U}", "Swamp", "{B}", "Mountain", "{R}", "Forest", "{G}").forEach((type, symbol) -> {
            if (text.contains(type) || text.contains(symbol) || text.contains("any color")) colors.add(symbol);
        });
        return colors;
    }

    /** Cheap artifacts that make mana come first, and then the most expensive card. */
    private int castOrder(CardView card) {
        if (card == null) return 0;
        int cost = manaValue(card);
        return advice.castOrder(this, card, isManaArtifact(card) && cost <= 2 ? 100 - cost : cost);
    }

    /** Another way to cast a card has a text about its cost, so there the whole card says what it does. */
    private static String textOf(LegalAction action, CardView card) {
        return action.text() == null || action.kind() == ActionKind.CAST && OTHER_COST.matcher(action.text()).find() ? lower(card) : action.text().toLowerCase(java.util.Locale.ROOT);
    }

    static boolean isCounterspell(LegalAction action, CardView card) { return action.kind() == ActionKind.CAST && COUNTERS.matcher(textOf(action, card)).find(); }

    static boolean isDamageSpell(LegalAction action, CardView card) { return action.kind() == ActionKind.CAST && !action.targets().isEmpty() && DAMAGE.matcher(textOf(action, card)).find(); }

    private boolean less(Habit habit) { return advice.way(habit) == Habit.Way.LESS; }

    private boolean more(Habit habit) { return advice.way(habit) == Habit.Way.MORE; }

    static boolean isManaArtifact(CardView card) { return card.typeLine().contains("Artifact") && lower(card).contains("{t}: add"); }

    private Optional<PlayerDecision> cast(LegalAction action, boolean myMain) {
        CardView card = known.get(action.cardId());
        if (card == null) return Optional.empty();
        String text = textOf(action, card);
        boolean permanent = !card.typeLine().contains("Instant") && !card.typeLine().contains("Sorcery");
        if (!action.targets().isEmpty()) return aimed(Action.CAST, action, card, text, myMain);
        if (!myMain || !worthCasting(card, text, permanent)) return Optional.empty();
        if (action.maximumX() != null && action.maximumX() < 2) return Optional.empty();
        return Optional.of(new Move(Action.CAST, card.id()).ability(action.ability()).x(action.maximumX()).decision());
    }

    /** For spells without targets. */
    private boolean worthCasting(CardView card, String text, boolean permanent) {
        int mine = worthOfCreatures(me), theirs = worthOfCreatures(opponent);
        if (card.typeLine().contains("Legendary") && me.battlefield().stream().anyMatch(own -> own.name().equals(card.name()))) return false;
        if (text.contains("destroy all creatures") || text.contains("damage to each creature") || text.contains("destroys all creatures")
                || text.contains("upkeep, destroy target nonartifact creature")) return theirs > mine + FEW_CARDS;
        if (text.contains("destroy all lands")) return mine > theirs + FEW_CARDS;
        if (text.contains("chooses a number of lands")) return resources(opponent) > resources(me) + 2;
        if (text.contains("hand") && text.contains("seven cards")) return me.handSize() <= FEW_CARDS;
        // It would not know how to live with these.
        if (text.contains("skip their untap steps") || text.contains("untap steps")) return false;
        if (text.contains("damage can't be prevented this turn")) return false;
        if (text.contains("twice the number of nonbasic lands")) return nonbasicLands(opponent) > nonbasicLands(me);
        // Mana that is not used is lost.
        return permanent || !text.contains("add {") && !text.contains("you may pay 1 life");
    }

    private static int nonbasicLands(PlayerInfo player) { return (int) player.battlefield().stream().filter(card -> isLand(card) && !card.typeLine().startsWith("Basic")).count(); }

    private static int resources(PlayerInfo player) { return player.handSize() + (int) player.battlefield().stream().filter(card -> isLand(card) || isCreature(card)).count(); }

    private int worthOfCreatures(PlayerInfo player) { return player.battlefield().stream().filter(RobotPlayer::isCreature).mapToInt(RobotPlayer::worth).sum(); }

    private Optional<PlayerDecision> use(LegalAction action, boolean myMain) {
        CardView card = known.get(action.cardId());
        if (card == null || action.taps().contains(card.id())) return Optional.empty();
        String text = action.text() == null ? lower(card) : action.text().toLowerCase(java.util.Locale.ROOT);
        // It would not know when to tap a land of the opponent.
        if (text.contains("tap target land")) return Optional.empty();
        if (!action.targets().isEmpty()) return isHarmful(text) ? aimed(Action.USE_ABILITY, action, card, text, myMain) : Optional.empty();
        if (myMain && isLand(card) && text.contains("search your library for") && me.life() > FEW_CARDS) return Optional.of(plain(Action.USE_ABILITY, action));
        // The cost can also be another permanent, which is seldom worth it.
        if (!myMain || action.sacrifice() || text.split(":", 2)[0].contains("sacrifice")) return Optional.empty();
        PlayerDecision plain = new Move(Action.USE_ABILITY, card.id()).ability(action.ability()).x(action.maximumX()).decision();
        if (text.contains("flip")) return opponent.battlefield().stream().anyMatch(theirs -> worth(theirs) >= 5) ? Optional.of(plain) : Optional.empty();
        if (text.contains("becomes a") && text.contains("creature")) {
            boolean safe = opponent.battlefield().stream().noneMatch(theirs -> isCreature(theirs) && !theirs.tapped() && power(theirs) >= 2);
            return !isCreature(card) && !card.summoningSick() && !card.tapped() && safe && view.step().name().startsWith("PRE") ? Optional.of(plain) : Optional.empty();
        }
        return DRAWS.matcher(text).find() || MAKES_TOKEN.matcher(text).find() ? Optional.of(plain) : Optional.empty();
    }

    /** A spell or an ability with targets. */
    private Optional<PlayerDecision> aimed(Action kind, LegalAction action, CardView card, String text, boolean myMain) {
        boolean harmful = isHarmful(text), counters = COUNTERS.matcher(text).find(), inCombat = FOR_ATTACKERS.matcher(text).find();
        Move move = new Move(kind, card.id()).ability(action.ability());
        // Pyroblast can be aimed at anything, but only does something to what is blue.
        if (text.contains("if it's blue")) {
            Stream<UUID> blue = counters ? view.stack().stream().filter(object -> !object.controllerId().equals(view.you()) && isBlue(object.card())).map(GameView.StackView::id)
                    : theirs(action.targets()).filter(RobotPlayer::isBlue).sorted(Comparator.comparingInt(RobotPlayer::worth).reversed()).map(CardView::id);
            return blue.filter(action.targets()::contains).findFirst().map(id -> move.targets(List.of(id)).decision());
        }
        if (counters && view.stack().stream().anyMatch(object -> action.targets().contains(object.id()))) {
            return view.stack().stream().filter(object -> action.targets().contains(object.id()) && !object.controllerId().equals(view.you()))
                    .reduce((first, last) -> last).filter(object -> !isAnswered(object)).map(object -> move.targets(List.of(object.id())).x(action.maximumX()).decision());
        }
        int most = action.maximumX() == null ? 0 : action.maximumX();
        Matcher damages = DAMAGE.matcher(text);
        if (damages.find()) {
            int damage = damages.group(1).equals("x") ? most : Integer.parseInt(damages.group(1));
            if (damage <= 0) return Optional.empty();
            boolean face = action.targets().contains(opponent.id()), lethal = face && opponent.life() <= damage;
            // Lands are only given up for the last points of damage.
            if (kind == Action.CAST && action.sacrifice() && !lethal) return Optional.empty();
            if (!myMain && !lethal && !inCombat) return Optional.empty();
            Optional<CardView> kill = theirs(action.targets()).filter(target -> isCreature(target) && left(target) <= damage).max(Comparator.comparingInt(RobotPlayer::worth));
            boolean costsSomething = kind == Action.CAST || action.sacrifice() || !text.startsWith("{t}");
            boolean spell = kind == Action.CAST, saved = spell && less(Habit.DAMAGE) && theirs(action.targets()).allMatch(RobotPlayer::isCreature);
            boolean goodKill = kill.isPresent() && !(spell && face && more(Habit.DAMAGE)) && worth(kill.get()) >= (spell && !saved ? FEW_CARDS + 1 : 1);
            if (lethal || face && !goodKill && !saved && (!costsSomething || kind == Action.CAST && (action.maximumX() == null || damage >= 4))) {
                return Optional.of(move.x(action.maximumX()).targets(repeated(action, opponent.id())).decision());
            }
            return !goodKill ? Optional.empty() : Optional.of(move.x(action.maximumX() == null ? null : Math.max(1, left(kill.get()))).targets(repeated(action, kill.get().id())).decision());
        }
        if (inCombat ? !harmful || view.attacks().isEmpty() : !myMain) return Optional.empty();
        if (action.maximumX() != null && most < 1) return Optional.empty();
        List<UUID> targets;
        if (harmful) {
            if (action.targets().contains(opponent.id())) {
                if (text.contains("discards") && opponent.handSize() == 0) return Optional.empty();
                Integer x = action.maximumX() == null ? null : text.contains("discards") ? Integer.valueOf(Math.min(most, opponent.handSize())) : action.maximumX();
                return Optional.of(move.x(x).targets(List.of(opponent.id())).decision());
            }
            boolean spendsLand = kind == Action.USE_ABILITY && action.sacrifice() && isLand(card);
            targets = theirs(action.targets()).filter(target -> !inCombat || view.attacks().stream().anyMatch(attack -> attack.attackerId().equals(target.id())))
                    .filter(target -> !text.contains("tap target") || inCombat || !target.tapped())
                    .filter(target -> !spendsLand || !target.typeLine().startsWith("Basic"))
                    .sorted(Comparator.comparingInt(RobotPlayer::worth).reversed()).map(CardView::id).toList();
        } else if (action.targets().contains(me.id())) {
            Integer x = action.maximumX() == null ? null : Integer.valueOf(Math.min(most, Math.max(1, me.librarySize() - 10)));
            return x != null && x < 2 ? Optional.empty() : Optional.of(move.x(x).targets(List.of(me.id())).decision());
        } else {
            boolean fromGraveyard = text.contains("graveyard");
            targets = action.targets().stream().map(known::get).filter(target -> target != null && (fromGraveyard || target.controllerId().equals(view.you())))
                    .sorted(Comparator.comparingInt(RobotPlayer::worth).reversed()).map(CardView::id).toList();
        }
        int wanted = Math.max(1, action.minimumTargets());
        if (targets.size() < wanted) return Optional.empty();
        return Optional.of(move.x(action.maximumX()).targets(targets.subList(0, wanted)).decision());
    }

    /** Whether something of its own is already waiting above it on the stack. */
    private boolean isAnswered(StackView object) { return view.stack().stream().anyMatch(other -> other.controllerId().equals(view.you()) && other.targets().contains(object.id())); }

    /** Damage that is divided is aimed at one target as many times as there is damage. */
    private static List<UUID> repeated(LegalAction action, UUID target) { return Collections.nCopies(Math.max(1, action.divided()), target); }

    Stream<CardView> theirs(List<UUID> ids) { return ids.stream().map(known::get).filter(card -> card != null && card.controllerId().equals(opponent.id())); }

    private static boolean isHarmful(String text) { return HARMFUL.matcher(text).find(); }

    /** A card that the robot can see; null for others. */
    CardView card(UUID id) { return known.get(id); }

    static PlayerDecision plain(Action kind, LegalAction action) { return plain(kind, action, action.maximumX()); }

    static PlayerDecision plain(Action kind, LegalAction action, Integer x) { return new Move(kind, action.cardId()).ability(action.ability()).x(x).decision(); }

    static PlayerDecision aimedAt(LegalAction action, CardView target) { return aimedAt(action, target.id(), null); }

    static PlayerDecision aimedAt(LegalAction action, UUID target, Integer x) { return aimedAt(action, List.of(target), x); }

    static PlayerDecision aimedAt(LegalAction action, List<UUID> targets, Integer x) {
        return new Move(action.kind() == ActionKind.CAST ? Action.CAST : Action.USE_ABILITY, action.cardId()).ability(action.ability()).x(x).targets(targets).decision();
    }

    // Everything else the server asks

    private PlayerDecision choose(DecisionView asked) {
        return switch (asked.kind()) {
            case "PLAY_OR_DRAW" -> of(more(Habit.START) ? Action.DRAW_FIRST : Action.PLAY_FIRST);
            case "KEEP_OR_MULLIGAN" -> of(isGoodHand() ? Action.KEEP : Action.MULLIGAN);
            case "PUT_ON_BOTTOM" -> new Move(Action.PUT_ON_BOTTOM, null).cards(worstInHand(asked.options(), asked.minimum())).decision();
            case "DECLARE_ATTACKERS" -> chosen(attackers(asked));
            case "DECLARE_BLOCKERS" -> new Move(Action.BLOCK, null).blocks(blocks(asked)).decision();
            case "ASSIGN_COMBAT_DAMAGE" -> new Move(Action.ASSIGN_DAMAGE, null).damage(damage(asked.divisions())).decision();
            case "DISCARD_TO_HAND_SIZE", "DISCARD_CARDS" -> chosen(worstInHand(asked.options(), asked.minimum()));
            case "SEARCH_LIBRARY" -> chosen(best(asked.options(), Math.max(1, asked.minimum()), this::worthFinding));
            case "RETURN_TO_HAND", "COPY_ARTIFACT" -> chosen(best(asked.options(), asked.maximum(), RobotPlayer::worth));
            case "ORDER_CARDS", "ORDER_TRIGGERS" -> chosen(asked.options());
            case "LOOK_AT_CARDS", "NEW_TARGETS" -> chosen(List.of());
            case "MAY", "PAY_COST" -> chosen(asked.prompt() != null && asked.prompt().contains("If you do, untap") ? untapping(asked) : asked.options().subList(0, 1));
            case "ORB_AIM" -> chosen(theirsFirst(asked.options()).subList(0, 1));
            case "ORB_GENTLEMAN" -> chosen(asked.options());
            // Against the one who flips, it is only asked while it has too little, and then standing would lose. 15 is seldom enough against an opponent.
            case "ORB_DRAW" -> chosen(!view.blackjack().flipperId().equals(view.you()) || view.blackjack().totals().getOrDefault(view.you(), 0) < (view.blackjack().gentleman() ? Math.max(16, view.blackjack().lowestHit()) : view.blackjack().lowestHit()) ? asked.options() : List.of());
            case "CHOOSE_OPTION" -> chosen(asked.prompt() != null && asked.prompt().contains("reveal a card at random from your hand") ? commonInHand(asked) : some(asked.options(), Math.max(1, asked.minimum())));
            case "UNTAP_ONE_LAND", "UNTAP_ONLY_ONE" -> chosen(best(asked.options(), Math.max(1, asked.minimum()), card -> isLand(card) ? 1 + colorsOf(card).size() : worth(card)));
            case "CHOOSE_UPKEEP_TARGET", "CHOOSE_SOURCE" -> chosen(theirsFirst(asked.options()).subList(0, Math.min(asked.options().size(), Math.max(1, asked.minimum()))));
            case "CHOOSE_TARGET", "CHOOSE_PERMANENTS", "CHOOSE_CARDS" -> chosen(byPrompt(asked));
            // What it has to give up.
            default -> chosen(best(asked.options(), asked.minimum(), card -> -worth(card)));
        };
    }

    /** The name for Cursed Scroll: the one it has most of. */
    private List<UUID> commonInHand(DecisionView asked) {
        Map<String, Long> names = view.hand().stream().collect(java.util.stream.Collectors.groupingBy(CardView::name, java.util.stream.Collectors.counting()));
        return asked.options().stream().max(Comparator.comparingLong(id -> names.getOrDefault(asked.labels().get(id), 0L))).map(List::of).orElse(List.of());
    }

    private List<UUID> byPrompt(DecisionView asked) {
        String prompt = asked.prompt() == null ? "" : asked.prompt().toLowerCase(java.util.Locale.ROOT);
        boolean harmful = isHarmful(prompt) || prompt.contains("sacrifice") || prompt.contains("discard") || prompt.contains("destroy");
        List<UUID> order = harmful ? theirsFirst(asked.options()) : best(asked.options(), asked.options().size(), card -> card.controllerId().equals(view.you()) ? worth(card) : -worth(card));
        int own = (int) asked.options().stream().filter(id -> !id.equals(opponent.id()) && theirs(List.of(id)).findAny().isEmpty()).count();
        // Of what may be left out, it only takes what helps it.
        int wanted = harmful ? asked.options().size() - own : own;
        return order.subList(0, Math.max(asked.minimum(), Math.min(asked.maximum(), wanted)));
    }

    /** The opponent, then the best of what the opponent has, and at last the worst of its own. */
    private List<UUID> theirsFirst(List<UUID> options) {
        return options.stream().sorted(Comparator.comparingInt((UUID id) -> {
            if (id.equals(opponent.id())) return 10_000;
            if (id.equals(me.id())) return -10_000;
            CardView card = known.get(id);
            return card == null ? 0 : card.controllerId().equals(opponent.id()) ? 100 + worth(card) : -worth(card);
        }).reversed()).toList();
    }

    private List<UUID> best(List<UUID> options, int count, java.util.function.ToIntFunction<CardView> worth) {
        return options.stream().sorted(Comparator.comparingInt((UUID id) -> known.containsKey(id) ? worth.applyAsInt(known.get(id)) : 0).reversed())
                .limit(count).toList();
    }

    private int worthFinding(CardView card) {
        int lands = (int) me.battlefield().stream().filter(RobotPlayer::isLand).count();
        if (isLand(card)) return lands + view.hand().stream().filter(RobotPlayer::isLand).count() < FEW_CARDS + 1 ? 50 + landWorth(card) : 0;
        return manaValue(card) <= lands + 1 ? 10 + worth(card) : 1;
    }

    /** Lands it does not need, and then the most expensive cards. */
    private List<UUID> worstInHand(List<UUID> options, int count) {
        List<UUID> left = new ArrayList<>(options), worst = new ArrayList<>();
        int lands = (int) me.battlefield().stream().filter(RobotPlayer::isLand).count();
        while (worst.size() < count && !left.isEmpty()) {
            long inHand = left.stream().map(known::get).filter(card -> card != null && isLand(card)).count();
            boolean spare = inHand > Math.max(0, FEW_CARDS + 1 - lands);
            UUID next = left.stream().max(Comparator.comparingInt((UUID id) -> {
                CardView card = known.get(id);
                return card == null ? 0 : isLand(card) ? spare ? 100 : -1 : manaValue(card);
            })).orElseThrow();
            left.remove(next);
            worst.add(next);
        }
        return worst;
    }

    private boolean isGoodHand() {
        long lands = view.hand().stream().filter(RobotPlayer::isLand).count();
        long cheapMana = view.hand().stream().filter(card -> isManaArtifact(card) && manaValue(card) <= 1).count();
        if (less(Habit.HANDS)) return me.mulligans() >= 1 || lands >= 1 && lands <= 6;
        long cheap = view.hand().stream().filter(card -> !isLand(card) && !isManaArtifact(card) && manaValue(card) <= 3).count();
        if (more(Habit.HANDS) && me.mulligans() < 2) return lands >= 2 && lands <= 4 && cheap >= 2;
        return me.mulligans() >= 2 || lands >= 1 && lands + cheapMana >= 2 && lands <= 5;
    }

    // Combat

    private List<UUID> attackers(DecisionView asked) {
        List<CardView> able = asked.options().stream().map(known::get).filter(card -> card != null && power(card) > 0)
                .sorted(Comparator.comparingInt(RobotPlayer::power).reversed()).toList();
        List<CardView> defenders = opponent.battlefield().stream().filter(card -> isCreature(card) && !card.tapped()).toList();
        // As if each defender stops the strongest attacker it can.
        int through = able.stream().skip(defenders.size()).mapToInt(RobotPlayer::power).sum();
        boolean winsNow = through >= opponent.life();
        int threat = opponent.battlefield().stream().filter(RobotPlayer::isCreature).mapToInt(RobotPlayer::power).sum();
        boolean staysHome = threat * (less(Habit.ATTACKS) ? 2 : 1) >= me.life();
        List<UUID> attackers = new ArrayList<>(asked.required());
        for (CardView card : able) {
            if (attackers.contains(card.id()) || attackers.size() >= asked.maximum()) continue;
            boolean lastsOneTurn = lower(card).contains("end step, sacrifice");
            if (winsNow || lastsOneTurn || (!staysHome || card.abilities().contains("vigilance")) && defenders.stream().allMatch(defender -> isGoodAttack(card, defender))) attackers.add(card.id());
        }
        return attackers;
    }

    private boolean isGoodAttack(CardView attacker, CardView defender) {
        if (attacker.abilities().contains("flying") && !defender.abilities().contains("flying") && !defender.abilities().contains("reach")) return true;
        boolean dies = power(defender) >= left(attacker), kills = power(attacker) >= left(defender);
        return !dies || kills && !less(Habit.ATTACKS) && (more(Habit.ATTACKS) || worth(attacker) <= worth(defender));
    }

    private Map<UUID, UUID> blocks(DecisionView asked) {
        Map<UUID, UUID> blocks = new LinkedHashMap<>();
        List<CardView> attackers = view.attacks().stream().map(attack -> known.get(attack.attackerId())).filter(card -> card != null)
                .sorted(Comparator.comparingInt(RobotPlayer::power).reversed()).toList();
        int incoming = attackers.stream().mapToInt(RobotPlayer::power).sum();
        for (CardView attacker : attackers) {
            boolean must = incoming >= me.life();
            Optional<CardView> blocker = asked.blocks().entrySet().stream().filter(entry -> entry.getValue().contains(attacker.id()) && !blocks.containsKey(entry.getKey()))
                    .map(entry -> known.get(entry.getKey())).filter(card -> card != null && (must || !less(Habit.BLOCKS) && blockWorth(card, attacker) > 0))
                    .max(Comparator.comparingInt(card -> blockWorth(card, attacker)));
            if (blocker.isEmpty()) continue;
            blocks.put(blocker.get().id(), attacker.id());
            incoming -= power(attacker);
        }
        for (UUID required : asked.required()) {
            if (!blocks.containsKey(required) && !asked.blocks().getOrDefault(required, List.of()).isEmpty()) blocks.put(required, asked.blocks().get(required).getFirst());
        }
        return inPairs(asked, blocks);
    }

    /** A creature with menace gets a second blocker if there is one that has nothing else to do, or else none. */
    private Map<UUID, UUID> inPairs(DecisionView asked, Map<UUID, UUID> blocks) {
        Map<UUID, UUID> all = new LinkedHashMap<>(blocks);
        for (UUID attacker : new HashSet<>(blocks.values())) {
            CardView card = known.get(attacker);
            if (card == null || !card.abilities().contains("menace") || Collections.frequency(all.values(), attacker) > 1) continue;
            Optional<UUID> second = asked.blocks().entrySet().stream().filter(entry -> !all.containsKey(entry.getKey()) && entry.getValue().contains(attacker)).map(Map.Entry::getKey).findFirst();
            if (second.isPresent()) all.put(second.get(), attacker);
            else all.values().removeIf(attacker::equals);
        }
        return all;
    }

    private int blockWorth(CardView blocker, CardView attacker) {
        boolean dies = power(attacker) >= left(blocker), kills = power(blocker) >= left(attacker);
        if (!dies) return 100 + (kills ? 100 : 0) - worth(blocker);
        int trade = 1 + worth(attacker) - worth(blocker);
        return !kills ? -worth(blocker) : more(Habit.BLOCKS) ? Math.max(1, trade) : trade;
    }

    /** Lethal damage to each blocker in turn; what is left goes to the player with trample, or else to the last blocker. */
    private static Map<UUID, Map<UUID, Integer>> damage(List<DamageDivision> divisions) {
        Map<UUID, Map<UUID, Integer>> all = new HashMap<>();
        for (DamageDivision division : divisions) {
            Map<UUID, Integer> damage = new LinkedHashMap<>();
            int left = division.power();
            UUID last = division.tramplesOver();
            List<Map.Entry<UUID, Integer>> weakestFirst = division.lethal().entrySet().stream().sorted(Map.Entry.comparingByValue()).toList();
            for (Map.Entry<UUID, Integer> blocker : weakestFirst) {
                int amount = Math.min(left, blocker.getValue());
                damage.put(blocker.getKey(), amount);
                left -= amount;
                if (division.tramplesOver() == null) last = blocker.getKey();
            }
            if (last != null) damage.merge(last, left, Integer::sum);
            all.put(division.attackerId(), damage);
        }
        return all;
    }

    // When the server has refused the first idea

    private PlayerDecision anything(DecisionView asked) {
        return switch (asked.kind()) {
            case "DECLARE_BLOCKERS" -> {
                Map<UUID, UUID> blocks = new LinkedHashMap<>();
                asked.required().forEach(id -> {
                    List<UUID> attackers = asked.blocks().getOrDefault(id, List.of());
                    if (!attackers.isEmpty()) blocks.put(id, attackers.get(random.nextInt(attackers.size())));
                });
                yield new Move(Action.BLOCK, null).blocks(inPairs(asked, blocks)).decision();
            }
            case "DECLARE_ATTACKERS" -> chosen(asked.required());
            case "PLAY_OR_DRAW" -> of(random.nextBoolean() ? Action.PLAY_FIRST : Action.DRAW_FIRST);
            case "KEEP_OR_MULLIGAN" -> of(Action.KEEP);
            case "PUT_ON_BOTTOM" -> new Move(Action.PUT_ON_BOTTOM, null).cards(some(asked.options(), asked.minimum())).decision();
            case "ASSIGN_COMBAT_DAMAGE" -> choose(asked);
            default -> chosen(some(asked.options(), asked.minimum() + random.nextInt(Math.max(1, Math.min(asked.maximum(), asked.options().size()) - asked.minimum() + 1))));
        };
    }

    private List<UUID> some(List<UUID> options, int count) {
        List<UUID> mixed = new ArrayList<>(options);
        for (int i = mixed.size() - 1; i > 0; i--) Collections.swap(mixed, i, random.nextInt(i + 1));
        return mixed.subList(0, Math.min(count, mixed.size()));
    }

    // Cards

    /** A rough price for a card, a little more than its mana cost for a creature that is large or flies. */
    static int worth(CardView card) {
        int cost = manaValue(card);
        if (isCreature(card)) return Math.max(cost, power(card) + left(card) / 2 + (card.abilities().contains("flying") ? 1 : 0)) + 1;
        if (isLand(card)) return card.typeLine().startsWith("Basic") ? 1 : 2;
        return isManaArtifact(card) ? cost + 3 : cost + 1;
    }

    static int manaValue(CardView card) {
        if (card.manaCost() == null) return 0;
        int value = 0;
        Matcher symbols = Pattern.compile("\\{([^}]+)}").matcher(card.manaCost());
        while (symbols.find()) {
            String symbol = symbols.group(1);
            value += symbol.equals("X") ? 0 : symbol.chars().allMatch(Character::isDigit) ? Integer.parseInt(symbol) : 1;
        }
        return value;
    }

    static boolean isCreature(CardView card) { return card.typeLine().contains("Creature"); }

    private static boolean isBlue(CardView card) { return card != null && card.colors().contains("U"); }

    static boolean isLand(CardView card) { return card.typeLine().contains("Land"); }

    static String lower(CardView card) { return card.rulesText() == null ? "" : card.rulesText().toLowerCase(java.util.Locale.ROOT); }

    static int power(CardView card) { return number(card.power()); }

    /** The toughness that is left. */
    static int left(CardView card) { return number(card.toughness()) - card.damage(); }

    private static int number(String text) {
        try {
            return text == null ? 0 : Integer.parseInt(text);
        } catch (NumberFormatException star) {
            return 0;
        }
    }

    // Decisions

    static PlayerDecision of(Action action) { return new Move(action, null).decision(); }

    static PlayerDecision chosen(List<UUID> cards) { return new Move(Action.CHOOSE, null).cards(cards).decision(); }

    /** Most of the fields of a decision are empty. */
    private static final class Move {
        private final Action action;
        private final UUID card;
        private Integer x;
        private String ability;
        private List<UUID> targets = List.of();
        private List<UUID> cards = List.of();
        private Map<UUID, UUID> blocks = Map.of();
        private Map<UUID, Map<UUID, Integer>> damage = Map.of();

        private Move(Action action, UUID card) {
            this.action = action;
            this.card = card;
        }

        private Move x(Integer value) { x = value; return this; }

        private Move ability(String key) { ability = key; return this; }

        private Move targets(List<UUID> ids) { targets = ids; return this; }

        private Move cards(List<UUID> ids) { cards = List.copyOf(ids); return this; }

        private Move blocks(Map<UUID, UUID> attackerByBlocker) { blocks = attackerByBlocker; return this; }

        private Move damage(Map<UUID, Map<UUID, Integer>> byAttacker) { damage = byAttacker; return this; }

        private PlayerDecision decision() {
            return new PlayerDecision(action, card, targets.isEmpty() ? null : targets.getFirst(), x, null, cards, blocks, damage, ability,
                    targets.size() < 2 ? List.of() : targets.subList(1, targets.size()), List.of(), Map.of(), null, null);
        }
    }
}
