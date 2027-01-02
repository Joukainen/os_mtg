package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.card.DeckList;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.deck.CardAccess;
import org.osswe.mtg.draft.DraftTable;
import org.osswe.mtg.draft.Tiebreakers;
import org.osswe.mtg.engine.GameRuleViolation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * The leagues, one for each month, see {@link League}. Nobody has to start anything: whoever asks first after a deadline makes the league go on.
 * A match is played when both are there, like a challenge, and the server writes the result down.
 */
@Component
class Leagues {
    static final int LONGEST_NOTE = 120, LONGEST_NAME = 60;
    /** A match that goes on at a deadline can be finished, but nobody waits longer than this. */
    static final Duration WAITS = Duration.ofHours(6);
    /** A league does not begin later in the month than this, when the server has been away. */
    static final Duration LATEST = Duration.ofDays(5);

    /** How long before a deadline a time must have been suggested, for the one who suggested it to win when the other never answers. */
    static final Duration ANSWER_IN_GROUP = Duration.ofDays(3), ANSWER_IN_CUP = Duration.ofDays(1);

    enum Stage { GROUPS, CUP, OVER }

    /** @param place shared by players who are the same in everything. The three shares are the official tiebreakers
     *  @param name  null for somebody who has deleted the account, here and below */
    record Row(int place, String name, int points, int wins, int draws, int losses, double opponentsMatches, double games, double opponentsGames) {}

    /** @param playing whether it goes on now
     *  @param over    whether there is a result
     *  @param winner  null for a draw, and until it is over
     *  @param unplayed whether the winner won without a match
     *  @param gamesOne how many games the first one won */
    record Match(String one, String two, boolean playing, boolean over, String winner, boolean unplayed, int gamesOne, int gamesTwo) {}

    record Group(int number, List<Row> rows, List<Match> matches) {}

    record Round(Instant ends, List<Match> matches) {}

    /** A match of yours that is not over.
     *  @param note when the opponent can play, in their own words
     *  @param time when one of you has suggested to play, or null
     *  @param agreed whether the other has said yes to it
     *  @param answerBefore when the last suggestion must come from you, to win if the opponent never answers */
    record Yours(String opponent, String note, Instant before, boolean playing, Instant time, boolean suggestedByYou, boolean agreed, Instant answerBefore) {}

    /** The deck that a player plays with in the whole league. Only they can see it.
     *  @param main the number of copies by card name */
    record Registered(String name, Map<String, Integer> main, Map<String, Integer> sideboard) {}

    /** @param group the number of yours, or null
     *  @param deck  yours. Null if you have none that can be played, and then you can still choose one */
    record Current(String month, Instant start, Instant groupsEnd, Instant end, Stage stage, Integer group, Registered deck, List<Group> groups, List<Round> rounds, String winner, List<Yours> yours) {}

    /** @param waiting those who have signed up
     *  @param fewest  how many it takes
     *  @param deck    yours, which you can change until the start, or null */
    record Next(String month, Instant start, boolean signedUp, List<String> waiting, int fewest, Registered deck) {}

    record Champion(String month, String name) {}

    /** @param note    what you have written about when you can play
     *  @param current the league that goes on, or else the last one; null before the first */
    record View(Next next, String note, Current current, List<Champion> champions) {}

    /** A match as it is stored. In the cup, {@code number} is the place in the round, and otherwise that of the group. */
    private record Pair(String league, int round, int number, String one, String two, int seedOne, int seedTwo, boolean playing, Integer winner, int gamesOne, int gamesTwo, int drawn,
                        boolean unplayed, int suggestedBy, Instant time, boolean agreed, Instant oneAnswered, Instant twoAnswered) {
        boolean has(String key) { return one.equals(key) || two.equals(key); }
        boolean isPair(String key, String other) { return has(key) && has(other) && !key.equals(other); }
        boolean over() { return winner != null; }
        String opponentOf(String key) { return one.equals(key) ? two : one; }
        /** The one who suggested a time that the other never answered. Empty if both or none of them have said anything. */
        Optional<String> waitedInVain(Instant before) {
            if (oneAnswered != null && twoAnswered == null && !oneAnswered.isAfter(before)) return Optional.of(one);
            return twoAnswered != null && oneAnswered == null && !twoAnswered.isAfter(before) ? Optional.of(two) : Optional.empty();
        }
        String won() { return winner == null || winner == 0 ? null : winner == 1 ? one : two; }
    }

    private record Member(String key, int group, String note) {}

    private record State(String league, Stage stage, String winner) {
        League plan() { return new League(YearMonth.parse(league)); }
    }

    private final JdbcClient database;
    private final Ratings ratings;
    private final CardAccess access;
    private final JsonMapper json;
    private final TransactionTemplate together;
    /** Null when there are no leagues here. */
    private final League first;

    /** @param first the month of the first league, like 2027-02, or nothing for none */
    @Autowired
    Leagues(JdbcClient database, Ratings ratings, PlatformTransactionManager transactions, CardAccess access, JsonMapper json, @Value("${os-swe.league.first}") String first) {
        this.database = database;
        this.ratings = ratings;
        this.access = access;
        this.json = json;
        together = new TransactionTemplate(transactions);
        this.first = first.isBlank() ? null : new League(YearMonth.parse(first.strip()));
    }

    /* ---- What the players do ---- */

    /** Empty when there are no leagues. */
    synchronized Optional<View> view(String player, Instant now) {
        if (first == null) return Optional.empty();
        goOn(now);
        String key = AccountService.key(player);
        League next = open(now);
        List<String> waiting = database.sql("SELECT account.name FROM league_player JOIN account ON name_key = owner_key WHERE league = ? ORDER BY signed_at, owner_key").param(next.month().toString()).query(String.class).list();
        boolean signedUp = waiting.stream().anyMatch(name -> AccountService.key(name).equals(key));
        String note = database.sql("SELECT note FROM league_player WHERE owner_key = ? ORDER BY league DESC LIMIT 1").param(key).query(String.class).optional().orElse("");
        List<Champion> champions = database.sql("SELECT league, name FROM league_state JOIN account ON name_key = winner_key WHERE stage = 'OVER' ORDER BY league DESC LIMIT 12")
                .query((row, number) -> new Champion(row.getString("league"), row.getString("name"))).list();
        State latest = database.sql("SELECT league, stage, winner_key FROM league_state ORDER BY league DESC LIMIT 1").query(Leagues::state).optional().orElse(null);
        return Optional.of(new View(new Next(next.month().toString(), next.start(), signedUp, waiting, League.FEWEST, registered(next.month().toString(), key)), note, latest == null ? null : current(latest, key), champions));
    }

    /** The next league that has not begun. */
    private League open(Instant now) {
        League next = League.at(now).next();
        return next.month().isBefore(first.month()) ? first : next;
    }

    /** Signs up for the next league, or changes the deck and the note of a player who has done so. The note follows to a league that goes on. */
    synchronized void signUp(String player, String note, Registered deck, Instant now) {
        require();
        goOn(now);
        Registered checked = checked(player, deck);
        String text = text(note);
        database.sql("INSERT INTO league_player (league, owner_key, signed_at, note) VALUES (?, ?, ?, '') ON CONFLICT (league, owner_key) DO NOTHING")
                .params(open(now).month().toString(), AccountService.key(player), now.getEpochSecond()).update();
        keep(open(now).month().toString(), player, checked);
        note(player, text);
    }

    /** Only before the league begins. Somebody without a deck that can be played can still choose one after that.
     *  @param month which league it is for */
    synchronized void changeDeck(String player, String month, Registered deck, Instant now) {
        require();
        goOn(now);
        Registered checked = checked(player, deck);
        String key = AccountService.key(player);
        boolean waits = database.sql("SELECT COUNT(*) FROM league_player WHERE owner_key = ? AND league = ? AND group_number IS NULL").params(key, month).query(Integer.class).single() > 0;
        if (!waits && members(month).stream().noneMatch(member -> member.key().equals(key))) throw new GameRuleViolation("You have not signed up for this league");
        if (!waits && deckOf(month, player).isPresent()) throw new GameRuleViolation("The league has begun, so your deck can no longer be changed");
        keep(month, player, checked);
    }

    private Registered checked(String player, Registered deck) {
        if (deck == null || deck.main() == null) throw new GameRuleViolation("Choose the deck you want to play with in the league");
        String name = deck.name() == null ? "" : deck.name().replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        if (name.isEmpty() || name.length() > LONGEST_NAME) throw new GameRuleViolation("Give the deck a name with at most " + LONGEST_NAME + " characters");
        try {
            DeckList list = DeckList.of(access.of(player), Ruleset.SWEDISH, deck.main(), deck.sideboard());
            return new Registered(name, list.main(), list.sideboard());
        } catch (IllegalArgumentException problem) {
            throw new GameRuleViolation(problem.getMessage());
        }
    }

    private void keep(String league, String player, Registered deck) {
        database.sql("INSERT INTO league_deck (league, owner_key, name, main, sideboard) VALUES (?, ?, ?, ?, ?) ON CONFLICT (league, owner_key) DO UPDATE SET name = excluded.name, main = excluded.main, sideboard = excluded.sideboard")
                .params(league, AccountService.key(player), deck.name(), json.writeValueAsString(deck.main()), json.writeValueAsString(deck.sideboard())).update();
    }

    private Registered registered(String league, String key) {
        return database.sql("SELECT name, main, sideboard FROM league_deck WHERE league = ? AND owner_key = ?").params(league, key)
                .query((row, number) -> new Registered(row.getString("name"), cards(row.getString("main")), cards(row.getString("sideboard")))).optional().orElse(null);
    }

    private Map<String, Integer> cards(String text) { return json.readValue(text, new TypeReference<java.util.TreeMap<String, Integer>>() {}); }

    /** Empty if there is none, or if the rules have changed so that it can no longer be played. */
    private Optional<DeckList> deckOf(String league, String player) {
        Registered deck = registered(league, AccountService.key(player));
        if (deck == null) return Optional.empty();
        try {
            return Optional.of(DeckList.of(access.of(player), Ruleset.SWEDISH, deck.main(), deck.sideboard()));
        } catch (IllegalArgumentException problem) {
            return Optional.empty();
        }
    }

    synchronized void note(String player, String note) {
        require();
        database.sql("UPDATE league_player SET note = ? WHERE owner_key = ?").params(text(note), AccountService.key(player)).update();
    }

    private static String text(String note) {
        String text = note == null ? "" : note.replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        if (text.length() > LONGEST_NOTE) throw new GameRuleViolation("Write at most " + LONGEST_NOTE + " signs");
        return text;
    }

    /** Only before the league begins. */
    synchronized void withdraw(String player, Instant now) {
        require();
        goOn(now);
        for (String table : List.of("league_deck", "league_player")) database.sql("DELETE FROM " + table + " WHERE league = ? AND owner_key = ?").params(open(now).month().toString(), AccountService.key(player)).update();
    }

    /** Suggests when to play the match against this opponent, or says yes if it is the time that the opponent has suggested. */
    synchronized void suggest(String player, String opponent, Instant wanted, Instant now) {
        require();
        goOn(now);
        Pair pair = toPlay(player, opponent).orElseThrow(() -> new GameRuleViolation("You have no match to play against " + opponent + " in the league now"));
        Instant time = wanted.truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
        int you = pair.one().equals(AccountService.key(player)) ? 1 : 2;
        boolean agreed = time.equals(pair.time()) && pair.suggestedBy() != you;
        if (!agreed && !time.isAfter(now)) throw new GameRuleViolation("Choose a time that has not been");
        if (!time.isBefore(ends(pair))) throw new GameRuleViolation("The match must be played before the deadline");
        String answered = you == 1 ? "one_answered" : "two_answered";
        database.sql("UPDATE league_match SET suggested_by = ?, suggested_time = ?, agreed = ?, " + answered + " = COALESCE(" + answered + ", ?) WHERE league = ? AND round = ? AND one_key = ? AND two_key = ?")
                .params(agreed ? pair.suggestedBy() : you, time.getEpochSecond(), agreed ? 1 : 0, now.getEpochSecond(), pair.league(), pair.round(), pair.one(), pair.two()).update();
    }

    private void require() { if (first == null) throw new GameRuleViolation("There is no league here"); }

    /* ---- What the lobby tells ---- */

    /** Whether the two have a match in the league that they can play now. */
    synchronized boolean canPlay(String one, String two, Instant now) {
        if (first == null) return false;
        goOn(now);
        // While the others wait for a match that goes on at the deadline, no new one begins.
        return toPlay(one, two).filter(pair -> now.isBefore(ends(pair))).isPresent();
    }

    /** The deck that the player has signed up with, for a match that they can play now. */
    synchronized DeckList deck(String player, String opponent) {
        return toPlay(player, opponent).flatMap(pair -> deckOf(pair.league(), player)).orElseThrow(() -> new GameRuleViolation(player + " has to choose a deck on the league page first"));
    }

    private Instant ends(Pair pair) {
        League plan = new League(YearMonth.parse(pair.league()));
        return pair.round() == 0 ? plan.groupsEnd() : plan.roundEnds(pair.round(), rounds(pairs(pair.league()).stream().filter(other -> other.round() > 0).toList()));
    }

    private Optional<Pair> toPlay(String one, String two) {
        String key = AccountService.key(one), other = AccountService.key(two);
        return states().stream().flatMap(state -> pairs(state.league()).stream().filter(pair -> !pair.over() && (pair.round() == 0) == (state.stage() == Stage.GROUPS))).filter(pair -> pair.isPair(key, other)).findFirst();
    }

    /** The two begin a match. The server can forget which one it was, so it is written down that it is the one in the league, or that it is not. */
    synchronized void begins(String one, String two, boolean inLeague) {
        if (first == null) return;
        String key = AccountService.key(one), other = AccountService.key(two);
        database.sql("UPDATE league_match SET playing = 0 WHERE playing = 1 AND (one_key = ? AND two_key = ? OR one_key = ? AND two_key = ?)").params(key, other, other, key).update();
        if (inLeague) toPlay(one, two).ifPresent(pair -> playing(pair, 1));
    }

    private void playing(Pair pair, int playing) {
        database.sql("UPDATE league_match SET playing = ? WHERE league = ? AND round = ? AND one_key = ? AND two_key = ?").params(playing, pair.league(), pair.round(), pair.one(), pair.two()).update();
    }

    /** A ranked match between the two is over. If it was not the one in the league, nothing happens.
     *  @param winner null for a draw. In the cup they have to play again then */
    synchronized void played(String one, String two, String winner, int gamesOne, int gamesTwo, int drawn, Instant now) {
        if (first == null) return;
        String key = AccountService.key(one), other = AccountService.key(two);
        Pair pair = states().stream().flatMap(state -> pairs(state.league()).stream()).filter(Pair::playing).filter(any -> any.isPair(key, other)).findFirst().orElse(null);
        if (pair == null) return;
        if (winner == null && pair.round() > 0) playing(pair, 0);
        else {
            boolean same = pair.one().equals(key);
            int won = winner == null ? 0 : AccountService.key(winner).equals(pair.one()) ? 1 : 2;
            decide(pair, won, same ? gamesOne : gamesTwo, same ? gamesTwo : gamesOne, drawn, false, now);
        }
        goOn(now);
    }

    /** Wins without a match, which counts as two games to none, like a round without an opponent in a tournament. */
    private void decideUnplayed(Pair pair, String winner, Instant now) {
        boolean one = pair.one().equals(winner);
        decide(pair, one ? 1 : 2, one ? 2 : 0, one ? 0 : 2, 0, true, now);
    }

    private void decide(Pair pair, int winner, int gamesOne, int gamesTwo, int drawn, boolean unplayed, Instant now) {
        database.sql("UPDATE league_match SET playing = 0, winner = ?, games_one = ?, games_two = ?, games_drawn = ?, unplayed = ?, ended_at = ? WHERE league = ? AND round = ? AND one_key = ? AND two_key = ?")
                .params(winner, gamesOne, gamesTwo, drawn, unplayed ? 1 : 0, now.getEpochSecond(), pair.league(), pair.round(), pair.one(), pair.two()).update();
    }

    /* ---- How a league goes on ---- */

    private void goOn(Instant now) {
        together.executeWithoutResult(all -> {
            League month = League.at(now);
            if (!month.month().isBefore(first.month())) begin(month, now);
            for (State state : states()) {
                Stage stage = state.stage();
                if (stage == Stage.GROUPS) stage = endGroups(state, now);
                if (stage == Stage.CUP) while (endRound(state, now)) { }
            }
        });
    }

    private void begin(League plan, Instant now) {
        String league = plan.month().toString();
        List<String> waiting = database.sql("SELECT DISTINCT owner_key FROM league_player WHERE league <= ? AND group_number IS NULL").param(league).query(String.class).list();
        if (waiting.isEmpty()) return;
        // Those who signed up for a league that never began are in this one.
        boolean begins = waiting.size() >= League.FEWEST && now.isBefore(plan.start().plus(LATEST)) && database.sql("SELECT COUNT(*) FROM league_state WHERE league = ?").param(league).query(Integer.class).single() == 0;
        move(begins ? league : plan.next().month().toString(), league);
        if (!begins) return;
        List<String> bestFirst = waiting.stream().sorted(Comparator.comparingInt((String key) -> -ratings.of(key, Rating.Kind.RANKED).rating()).thenComparing(key -> lot(league, key))).toList();
        List<List<String>> groups = League.groups(bestFirst);
        for (int number = 1; number <= groups.size(); number++) {
            List<String> group = groups.get(number - 1);
            for (int i = 0; i < group.size(); i++) {
                database.sql("UPDATE league_player SET group_number = ? WHERE league = ? AND owner_key = ?").params(number, league, group.get(i)).update();
                for (int j = i + 1; j < group.size(); j++) add(league, 0, number, group.get(i), group.get(j), 0, 0);
            }
        }
        database.sql("INSERT INTO league_state (league, stage) VALUES (?, 'GROUPS')").param(league).update();
    }

    /** Moves everybody who waits in this league or an older one. */
    private void move(String to, String league) {
        String waits = "EXISTS (SELECT 1 FROM league_player WHERE league_player.league = league_deck.league AND league_player.owner_key = league_deck.owner_key AND group_number IS NULL) AND league <= ? AND league <> ?";
        database.sql("INSERT INTO league_deck (league, owner_key, name, main, sideboard) SELECT ?, owner_key, name, main, sideboard FROM league_deck WHERE " + waits + " ON CONFLICT (league, owner_key) DO NOTHING").params(to, league, to).update();
        database.sql("DELETE FROM league_deck WHERE " + waits).params(league, to).update();
        database.sql("INSERT INTO league_player (league, owner_key, signed_at, note) SELECT ?, owner_key, signed_at, note FROM league_player WHERE league <= ? AND league <> ? AND group_number IS NULL ON CONFLICT (league, owner_key) DO NOTHING")
                .params(to, league, to).update();
        database.sql("DELETE FROM league_player WHERE league <= ? AND league <> ? AND group_number IS NULL").params(league, to).update();
    }

    private void add(String league, int round, int number, String one, String two, int seedOne, int seedTwo) {
        database.sql("INSERT INTO league_match (league, round, number, one_key, two_key, seed_one, seed_two) VALUES (?, ?, ?, ?, ?, ?, ?)").params(league, round, number, one, two, seedOne, seedTwo).update();
    }

    /** Whether nobody has to wait for these matches any longer. */
    private static boolean isDone(List<Pair> pairs, Instant ends, Instant now) {
        return pairs.stream().allMatch(pair -> pair.over() || isGone(pair.one()) || isGone(pair.two())) || !now.isBefore(ends) && (pairs.stream().noneMatch(Pair::playing) || !now.isBefore(ends.plus(WAITS)));
    }

    /** The key of somebody who has deleted the account, see {@link AccountService#delete}. */
    private static boolean isGone(String key) { return key.startsWith("#"); }

    /** The one who is still here, or who waited for an answer. */
    private static Optional<String> winnerWithoutMatch(Pair pair, Instant before) {
        if (isGone(pair.one()) != isGone(pair.two())) return Optional.of(isGone(pair.one()) ? pair.two() : pair.one());
        return pair.waitedInVain(before);
    }

    private Stage endGroups(State state, Instant now) {
        Instant ends = state.plan().groupsEnd();
        if (!isDone(pairs(state.league()), ends, now)) return Stage.GROUPS;
        for (Pair pair : pairs(state.league())) if (!pair.over()) winnerWithoutMatch(pair, ends.minus(ANSWER_IN_GROUP)).ifPresent(winner -> decideUnplayed(pair, winner, now));
        List<Pair> pairs = pairs(state.league());
        Map<Integer, List<DraftTable.Standing>> groups = standings(state.league(), pairs);
        List<DraftTable.Standing> ready = groups.values().stream().flatMap(standings -> bestFirst(standings, state.league()).stream()).filter(row -> row.wins() + row.draws() + row.losses() > 0 && !isGone(row.player())).toList();
        Map<String, Integer> places = new HashMap<>(), groupOf = new HashMap<>();
        groups.forEach((number, standings) -> standings.forEach(row -> groupOf.put(row.player(), number)));
        for (List<DraftTable.Standing> standings : groups.values()) {
            int place = 0;
            for (DraftTable.Standing row : bestFirst(standings, state.league())) if (ready.contains(row)) places.put(row.player(), ++place);
        }
        // All the winners of the groups come before the second ones. The groups can have different sizes, so the points are counted for each match.
        List<String> best = ready.stream().sorted(Comparator.comparingInt((DraftTable.Standing row) -> places.get(row.player()))
                .thenComparingDouble(row -> -row.points() / (double) (row.wins() + row.draws() + row.losses())).thenComparingDouble(row -> -row.opponentsMatches())
                .thenComparingDouble(row -> -row.games()).thenComparing(row -> lot(state.league(), row.player()))).map(DraftTable.Standing::player).toList();
        int players = League.inCup(groups.size(), best.size());
        if (players == 0) return over(state.league(), best.isEmpty() ? null : best.getFirst());
        List<int[]> first = League.firstRound(players);
        spread(first, place -> groupOf.get(best.get(place - 1)));
        for (int number = 0; number < first.size(); number++) {
            int one = first.get(number)[0], two = first.get(number)[1];
            add(state.league(), 1, number, best.get(one - 1), best.get(two - 1), one, two);
        }
        return stage(state.league(), Stage.CUP);
    }

    /** Lets two who have met in their group meet others in the first round, if there is somebody to change opponent with. */
    private static void spread(List<int[]> matches, java.util.function.IntFunction<Integer> groupOf) {
        for (int[] match : matches) {
            if (!groupOf.apply(match[0]).equals(groupOf.apply(match[1]))) continue;
            matches.stream().filter(other -> !groupOf.apply(match[0]).equals(groupOf.apply(other[1])) && !groupOf.apply(other[0]).equals(groupOf.apply(match[1]))).findFirst().ifPresent(other -> {
                int opponent = match[1];
                match[1] = other[1];
                other[1] = opponent;
            });
        }
    }

    private Stage stage(String league, Stage stage) {
        database.sql("UPDATE league_state SET stage = ? WHERE league = ?").params(stage.name(), league).update();
        // A match that was never finished.
        database.sql("UPDATE league_match SET playing = 0 WHERE league = ? AND round = 0").param(league).update();
        return stage;
    }

    private Stage over(String league, String winner) {
        database.sql("UPDATE league_state SET winner_key = ? WHERE league = ?").params(winner, league).update();
        return stage(league, Stage.OVER);
    }

    /** Ends the last round of the cup if it is done, and makes the next one. Returns whether there is a new round. */
    private boolean endRound(State state, Instant now) {
        List<Pair> cup = pairs(state.league()).stream().filter(pair -> pair.round() > 0).toList();
        int round = cup.stream().mapToInt(Pair::round).max().orElseThrow();
        List<Pair> pairs = cup.stream().filter(pair -> pair.round() == round).toList();
        Instant ends = state.plan().roundEnds(round, rounds(cup));
        if (!isDone(pairs, ends, now)) return false;
        // When neither of them can be blamed more than the other, the one with the best place goes on.
        for (Pair pair : pairs) if (!pair.over()) decideUnplayed(pair, winnerWithoutMatch(pair, ends.minus(ANSWER_IN_CUP)).orElse(pair.one()), now);
        List<Pair> done = pairs(state.league()).stream().filter(pair -> pair.round() == round).toList();
        if (done.size() == 1) {
            over(state.league(), done.getFirst().won());
            return false;
        }
        for (int number = 0; number < done.size() / 2; number++) {
            Pair left = done.get(number * 2), right = done.get(number * 2 + 1);
            int seedLeft = left.winner() == 1 ? left.seedOne() : left.seedTwo(), seedRight = right.winner() == 1 ? right.seedOne() : right.seedTwo();
            if (seedLeft < seedRight) add(state.league(), round + 1, number, left.won(), right.won(), seedLeft, seedRight);
            else add(state.league(), round + 1, number, right.won(), left.won(), seedRight, seedLeft);
        }
        return true;
    }

    private static int rounds(List<Pair> cup) { return Integer.numberOfTrailingZeros((int) cup.stream().filter(pair -> pair.round() == 1).count()) + 1; }

    /** Decides between players who are the same in everything. It looks random, but is the same each time. */
    private static int lot(String league, String key) { return (key + league).hashCode() * 31 ^ league.hashCode(); }

    private static List<DraftTable.Standing> bestFirst(List<DraftTable.Standing> standings, String league) {
        return standings.stream().sorted(Comparator.comparingInt(DraftTable.Standing::place).thenComparing(row -> lot(league, row.player()))).toList();
    }

    /* ---- What is stored ---- */

    private List<State> states() { return database.sql("SELECT league, stage, winner_key FROM league_state WHERE stage <> 'OVER' ORDER BY league").query(Leagues::state).list(); }

    private static State state(java.sql.ResultSet row, int number) throws java.sql.SQLException { return new State(row.getString("league"), Stage.valueOf(row.getString("stage")), row.getString("winner_key")); }

    private List<Pair> pairs(String league) {
        return database.sql("SELECT * FROM league_match WHERE league = ? ORDER BY round, number, one_key, two_key").param(league).query((row, number) -> {
            int winner = row.getInt("winner");
            return new Pair(league, row.getInt("round"), row.getInt("number"), row.getString("one_key"), row.getString("two_key"), row.getInt("seed_one"), row.getInt("seed_two"),
                    row.getInt("playing") == 1, winner < 0 ? null : winner, row.getInt("games_one"), row.getInt("games_two"), row.getInt("games_drawn"),
                    row.getInt("unplayed") == 1, row.getInt("suggested_by"), time(row, "suggested_time"), row.getInt("agreed") == 1, time(row, "one_answered"), time(row, "two_answered"));
        }).list();
    }

    private static Instant time(java.sql.ResultSet row, String column) throws java.sql.SQLException {
        long seconds = row.getLong(column);
        return row.wasNull() ? null : Instant.ofEpochSecond(seconds);
    }

    private List<Member> members(String league) {
        return database.sql("SELECT owner_key, group_number, note FROM league_player WHERE league = ? AND group_number IS NOT NULL ORDER BY group_number, owner_key").param(league)
                .query((row, number) -> new Member(row.getString("owner_key"), row.getInt("group_number"), row.getString("note"))).list();
    }

    /** By the number of the group, with the keys of the players. */
    private Map<Integer, List<DraftTable.Standing>> standings(String league, List<Pair> pairs) {
        Map<Integer, List<DraftTable.Standing>> groups = new java.util.TreeMap<>();
        List<Member> members = members(league);
        for (int number : members.stream().map(Member::group).distinct().toList()) {
            List<DraftTable.Match> played = pairs.stream().filter(pair -> pair.round() == 0 && pair.number() == number && pair.over())
                    .map(pair -> new DraftTable.Match(pair.one(), pair.two(), true, true, pair.won(), new DraftTable.Score(pair.gamesOne(), pair.gamesTwo(), pair.drawn()))).toList();
            groups.put(number, Tiebreakers.standings(members.stream().filter(member -> member.group() == number).map(Member::key).toList(), played));
        }
        return groups;
    }

    private Current current(State state, String you) {
        League plan = state.plan();
        List<Pair> pairs = pairs(state.league()), cup = pairs.stream().filter(pair -> pair.round() > 0).toList();
        List<Member> members = members(state.league());
        Map<String, String> names = new HashMap<>();
        database.sql("SELECT name_key, name FROM account JOIN league_player ON owner_key = name_key WHERE league = ?").param(state.league()).query(row -> { names.put(row.getString("name_key"), row.getString("name")); });
        java.util.function.Function<Pair, Match> shown = pair -> new Match(names.get(pair.one()), names.get(pair.two()), pair.playing(), pair.over(), pair.won() == null ? null : names.get(pair.won()), pair.unplayed(), pair.gamesOne(), pair.gamesTwo());
        List<Group> groups = new ArrayList<>();
        standings(state.league(), pairs).forEach((number, rows) -> groups.add(new Group(number, rows.stream().map(row -> new Row(row.place(), names.get(row.player()), row.points(), row.wins(), row.draws(), row.losses(),
                row.opponentsMatches(), row.games(), row.opponentsGames())).toList(), pairs.stream().filter(pair -> pair.round() == 0 && pair.number() == number).map(shown).toList())));
        int count = cup.isEmpty() ? 0 : rounds(cup);
        List<Round> rounds = Stream.iterate(1, round -> round <= count, round -> round + 1).map(round -> new Round(plan.roundEnds(round, count), cup.stream().filter(pair -> pair.round() == round).map(shown).toList())).toList();
        Map<String, String> notes = new HashMap<>();
        members.forEach(member -> notes.put(member.key(), member.note()));
        List<Yours> yours = state.stage() == Stage.OVER ? List.of() : pairs.stream().filter(pair -> pair.has(you) && !pair.over() && (pair.round() == 0) == (state.stage() == Stage.GROUPS) && !isGone(pair.opponentOf(you)))
                .map(pair -> {
                    Instant before = pair.round() == 0 ? plan.groupsEnd() : plan.roundEnds(pair.round(), count);
                    return new Yours(names.get(pair.opponentOf(you)), notes.get(pair.opponentOf(you)), before, pair.playing(), pair.time(), pair.time() != null && pair.one().equals(you) == (pair.suggestedBy() == 1), pair.agreed(),
                            before.minus(pair.round() == 0 ? ANSWER_IN_GROUP : ANSWER_IN_CUP));
                }).toList();
        return new Current(state.league(), plan.start(), plan.groupsEnd(), plan.end(), state.stage(), members.stream().filter(member -> member.key().equals(you)).map(Member::group).findFirst().orElse(null),
                names.containsKey(you) && deckOf(state.league(), names.get(you)).isPresent() ? registered(state.league(), you) : null, groups, rounds, state.winner() == null ? null : names.get(state.winner()), yours);
    }
}
