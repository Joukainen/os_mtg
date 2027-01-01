package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.draft.Draft;
import org.osswe.mtg.draft.DraftTable;
import org.osswe.mtg.draft.DraftTable.Match;
import org.osswe.mtg.draft.DraftTable.Phase;
import org.osswe.mtg.engine.GameRuleViolation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * The tables where players draft. A draft that has started goes on after a restart of the server.
 * Not safe for several threads; the lobby guards it, starts the matches, and checks that the players are free.
 */
final class Drafts {
    private static final Logger LOG = LoggerFactory.getLogger(Drafts.class);
    /** How long a player without a connection keeps the seat at a table that is not full yet. */
    static final Duration AWAY = Duration.ofMinutes(1);
    /** How long the others wait for the deck of a player without a connection, when they have finished their own. */
    static final Duration ABSENT = Duration.ofMinutes(2);
    /** How long the result can be seen. */
    static final Duration SHOWN = Duration.ofMinutes(30);
    /** How long a draft still waits when the player has finished the game against a person, so that they can find their way back. */
    static final Duration BACK = Duration.ofSeconds(10);
    private static final int FORMAT = 7;

    private record SavedDraft(int draftFormat, DraftTable.Saved table) {}

    private final CardCatalog catalog;
    private final Draft.Settings settings;
    private final GameStore store;
    private final InstantSource time;
    private final TrainingGames training;
    private final Map<UUID, DraftTable> tables = new LinkedHashMap<>();
    /** The change that was saved last. */
    private final Map<UUID, Long> saved = new HashMap<>();
    private final Map<UUID, Instant> over = new HashMap<>();
    /** The time at each table. */
    private final Map<UUID, DraftClock> clocks = new HashMap<>();
    /** When somebody at the table played outside the draft last. */
    private final Map<UUID, Instant> playedOutside = new HashMap<>();
    /** Since when the players at the tables have been without a connection. */
    private final Map<String, Instant> away = new HashMap<>();
    /** The robots that belong to somebody, by name, with their owners. */
    private final Map<String, String> owners = new HashMap<>();
    /** Whether they follow the plan of their owner in a draft now, by name. */
    private final Map<String, BooleanSupplier> plans = new HashMap<>();
    private final DraftTable.Owners robotOwners = new DraftTable.Owners() {
        @Override public boolean owns(String player, String robot) { return Drafts.this.owns(player, robot); }
        @Override public boolean isPlanned(String robot) { return plans.getOrDefault(robot, () -> false).getAsBoolean(); }
    };

    Drafts(CardCatalog catalog, Draft.Settings settings, GameStore store, InstantSource time, TrainingGames training) {
        this.catalog = catalog;
        this.settings = settings;
        this.store = store;
        this.time = time;
        this.training = training;
    }

    static boolean isDraft(byte[] json) { return SavedGame.JSON.readTree(json).has("draftFormat"); }

    /** @param isPlayed whether two players have a match that is not over */
    void restore(byte[] json, Predicate<Match> isPlayed) {
        JsonNode read = SavedGame.JSON.readTree(json);
        if (read instanceof ObjectNode old && old.get("table") instanceof ObjectNode table && old.get("draftFormat").asInt() < FORMAT) {
            // All packs were standard packs.
            if (old.get("draftFormat").asInt() == 1) ((ObjectNode) table.get("options")).put("strong", false);
            // Nobody was asked.
            if (old.get("draftFormat").asInt() < 3) table.putObject("learning");
            // The robots did not play.
            if (old.get("draftFormat").asInt() < 4) table.get("entrants").forEach(entrant -> ((ObjectNode) entrant).put("robot", false));
            // There were only packs.
            if (old.get("draftFormat").asInt() < 5) {
                ((ObjectNode) table.get("options")).put("grid", false);
                table.putNull("grid");
            }
            // Nobody knew how many cards were taken each time.
            if (old.get("draftFormat").asInt() < 6) table.path("grid").path("seats").forEach(seat -> ((ObjectNode) seat).putArray("sizes"));
            // Only the winner was kept. The loser is taken to have won no game.
            int needed = table.get("options").get("bestOf").asInt() / 2 + 1;
            table.get("rounds").forEach(round -> round.forEach(match -> {
                ((ObjectNode) match).putNull("score");
                if (!match.get("over").asBoolean()) return;
                String winner = match.get("winner").asString(null);
                ((ObjectNode) match).putObject("score").put("one", match.get("one").asString().equals(winner) ? needed : 0)
                        .put("two", winner != null && !match.get("one").asString().equals(winner) ? needed : 0).put("drawn", winner == null ? 1 : 0);
            }));
            old.put("draftFormat", FORMAT);
        }
        if (read.get("draftFormat").asInt() != FORMAT) throw new IllegalArgumentException("Unknown format " + read.get("draftFormat"));
        DraftClock clock = new DraftClock(time);
        DraftTable table = new DraftTable(catalog, SavedGame.JSON.treeToValue(read, SavedDraft.class).table(), isPlayed, new SecureRandom(), clock, robotOwners);
        tables.put(table.id(), table);
        clocks.put(table.id(), clock);
        table.players().forEach(player -> connectionChanged(player, false));
    }

    void open(String player, DraftTable.Options options) {
        leaveOld(player);
        DraftClock clock = new DraftClock(time);
        DraftTable table = new DraftTable(catalog, options, settings, player, new SecureRandom(), clock, robotOwners);
        tables.put(table.id(), table);
        clocks.put(table.id(), clock);
        learnFrom(player, table);
    }

    void join(String player, UUID id) {
        DraftTable table = tables.get(id);
        if (table == null) throw new GameRuleViolation("This draft is no longer there");
        table.sit(player);
        // The one that is over is only left when the new one had a seat.
        tables.values().stream().filter(other -> other != table && other.players().contains(player)).toList().forEach(other -> leave(other, player));
        learnFrom(player, table(player));
    }

    /** Leaves the table of a draft that is over. */
    void leaveOld(String player) { tableOf(player).filter(table -> table.phase() == Phase.OVER).ifPresent(table -> leave(table, player)); }

    /** Those who play again after the draft keep their table. */
    void goesOn(DraftTable table) { if (over.containsKey(table.id())) over.put(table.id(), time.instant()); }

    /** The draft that is over, where both still sit. Robots do not leave. */
    Optional<DraftTable> finishedBy(String one, String two) {
        return tableOf(one).filter(table -> table.phase() == Phase.OVER && (table.players().contains(two) || table.robots().contains(two)));
    }

    /** The owner of the server gives all their drafts to the robots, but can still say no to one of them. */
    private void learnFrom(String player, DraftTable table) { if (training.keeps(player)) table.allowLearning(player, true); }

    private boolean owns(String player, String robot) { return owners.containsKey(robot) && AccountService.key(owners.get(robot)).equals(AccountService.key(player)); }

    void addOwner(String robot, String owner, BooleanSupplier hasPlan) {
        owners.put(robot, owner);
        plans.put(robot, hasPlan);
    }

    /** @param isFree whether a robot can sit down. The robots of those at the table come first, and then {@code others} */
    void start(String player, Predicate<String> isFree, List<String> others) {
        DraftTable table = table(player);
        List<String> robots = new ArrayList<>(table.players().stream().flatMap(owner -> owners.keySet().stream().filter(robot -> owns(owner, robot) && isFree.test(robot))).toList());
        robots.addAll(others);
        table.start(player, robots);
    }

    boolean hasRobot(String name) { return tables.values().stream().anyMatch(table -> table.robots().contains(name)); }

    void leave(String player) { leave(table(player), player); }

    private void leave(DraftTable table, String player) {
        DraftTable.Phase before = table.phase();
        table.leave(player);
        if (before != Phase.OPEN) training.drafted(table, player);
    }

    Optional<DraftTable> tableOf(String player) { return tables.values().stream().filter(table -> table.players().contains(player)).findFirst(); }

    DraftTable table(String player) { return tableOf(player).orElseThrow(() -> new GameRuleViolation("You are not in a draft")); }

    /** Whether the player drafts or has more matches to play. */
    boolean isBusy(String player) {
        return tables.values().stream().anyMatch(table -> table.phase() != Phase.OVER && (table.players().contains(player) || table.robots().contains(player)));
    }

    /** Whether the player drafts, or has matches left, and nobody but robots waits for them. */
    boolean isAmongRobots(String player) {
        return tableOf(player).filter(table -> table.phase() != Phase.OPEN && table.phase() != Phase.OVER && table.players().size() == 1).isPresent();
    }

    /**
     * Lets the table wait while its only player plays a person, and a moment afterwards. Call it often.
     *
     * @return whether it waits now
     */
    boolean waits(DraftTable table, boolean playsOutside) {
        Instant now = time.instant();
        if (playsOutside) playedOutside.put(table.id(), now);
        boolean waits = playedOutside.containsKey(table.id()) && now.isBefore(playedOutside.get(table.id()).plus(BACK));
        if (waits) {
            clocks.get(table.id()).stop();
        } else {
            clocks.get(table.id()).go();
            playedOutside.remove(table.id());
        }
        return waits;
    }

    boolean isWaiting(DraftTable table) { return clocks.get(table.id()).isStopped(); }

    Collection<DraftTable> all() { return List.copyOf(tables.values()); }

    List<DraftTable> openTables() { return tables.values().stream().filter(table -> table.phase() == Phase.OPEN).toList(); }

    void connectionChanged(String player, boolean online) {
        if (online) away.remove(player);
        else away.putIfAbsent(player, time.instant());
    }

    /** Whether the player has been away for so long that nobody needs to wait for their deck. */
    boolean isAbsent(String player) { return away.containsKey(player) && !time.instant().isBefore(away.get(player).plus(ABSENT)); }

    /** Removes players and tables that nobody waits for. */
    void removeOld() {
        Instant now = time.instant();
        away.keySet().removeIf(player -> {
            Optional<DraftTable> table = tableOf(player);
            if (table.isEmpty()) return true;
            if (table.get().phase() != Phase.OPEN || now.isBefore(away.get(player).plus(AWAY))) return false;
            table.get().leave(player);
            return true;
        });
        for (DraftTable table : all()) {
            if (table.phase() == Phase.OVER && over.computeIfAbsent(table.id(), id -> now).plus(SHOWN).isAfter(now) && !table.players().isEmpty()) continue;
            if (table.phase() != Phase.OVER && !table.players().isEmpty()) continue;
            tables.remove(table.id());
            over.remove(table.id());
            clocks.remove(table.id());
            playedOutside.remove(table.id());
            keep(table.id(), () -> store.delete(table.id()));
            saved.remove(table.id());
        }
    }

    /** The draft goes on even if it cannot be saved. */
    void save() {
        for (DraftTable table : tables.values()) {
            if (table.phase() == Phase.OPEN || Long.valueOf(table.revision()).equals(saved.put(table.id(), table.revision()))) continue;
            // Somebody who has left has been asked for the last time.
            if (table.phase() == Phase.OVER) table.players().forEach(player -> training.drafted(table, player));
            keep(table.id(), () -> {
                if (table.phase() == Phase.OVER) store.delete(table.id());
                else store.save(table.id(), SavedGame.JSON.writeValueAsBytes(new SavedDraft(FORMAT, table.saved())));
            });
        }
    }

    private static void keep(UUID id, Runnable change) {
        try {
            change.run();
        } catch (RuntimeException failure) {
            LOG.error("Draft {} could not be saved", id, failure);
        }
    }
}
