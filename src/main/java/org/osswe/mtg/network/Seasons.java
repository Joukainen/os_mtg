package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

/** Counts the ranked matches of the season, and writes down the best when it is over. Nothing changes that list afterwards, except that an account is deleted. */
@Component
class Seasons {
    /** @param place from 1 */
    record Place(int place, String name) {}

    /** @param matches   how many ranked matches you have played in the season
     *  @param opponents how many different players you have met in them */
    record You(int matches, int opponents) {}

    /**
     * @param players how many have played enough to count
     * @param ended   when the places were written down; null while the season goes on
     * @param top     the best, who can still change while {@code ended} is null. Only names, and never a rating
     */
    record View(int number, Instant start, Instant end, int players, int playersNeeded, int matches, int placeMatches, int placeOpponents, int badges, Instant ended, You you, List<Place> top) {}

    private static final ZoneId SWEDEN = ZoneId.of("Europe/Stockholm");
    /** Every match once for each of the two. */
    private static final String PLAYED = """
            (SELECT one_key AS who, two_key AS met FROM season_match WHERE season = :season
             UNION ALL SELECT two_key, one_key FROM season_match WHERE season = :season)""";

    private final JdbcClient database;
    /** Null when there is none. */
    private final Season season;
    private volatile List<String> champions;

    /** @param start and {@code end} are Swedish time, like 2027-02-01T00:00. Without a start, there is no season */
    @Autowired
    Seasons(JdbcClient database, @Value("${os-swe.season.number}") int number, @Value("${os-swe.season.start}") String start, @Value("${os-swe.season.end}") String end, @Value("${os-swe.season.players}") int players) {
        this(database, start.isBlank() ? null : new Season(number, swedish(start), swedish(end), players));
    }

    Seasons(JdbcClient database, Season season) {
        this.database = database;
        this.season = season;
        champions = readChampions();
    }

    private static Instant swedish(String time) { return LocalDateTime.parse(time.strip()).atZone(SWEDEN).toInstant(); }

    /** A ranked match is over, and the ratings are saved. Call {@link #endIfOver} before they are.
     *  @param winner null for a draw */
    synchronized void played(String one, String two, String winner, Instant when) {
        if (season == null || when.isBefore(season.start()) || ended().isPresent()) return;
        database.sql("INSERT INTO season_match (id, season, one_key, two_key, winner, played_at) VALUES (?, ?, ?, ?, ?, ?)")
                .params(UUID.randomUUID().toString(), season.number(), AccountService.key(one), AccountService.key(two), winner == null ? 0 : winner.equals(one) ? 1 : 2, when.getEpochSecond()).update();
        endIfOver(when);
    }

    /** Writes the best down when the time is up and enough have played. */
    synchronized void endIfOver(Instant now) {
        if (season == null || now.isBefore(season.end()) || ended().isPresent() || players() < season.players()) return;
        // What is left if the server stopped in the middle the last time. The season is not over before its own line is there.
        database.sql("DELETE FROM season_place WHERE season = ?").param(season.number()).update();
        for (Place place : best())
            database.sql("INSERT INTO season_place (season, place, owner_key) VALUES (?, ?, ?)").params(season.number(), place.place(), AccountService.key(place.name())).update();
        database.sql("INSERT INTO season_end (season, ended_at) VALUES (?, ?)").params(season.number(), now.getEpochSecond()).update();
        champions = readChampions();
    }

    /** Empty when there is no season. */
    synchronized Optional<View> view(String player, Instant now) {
        if (season == null) return Optional.empty();
        endIfOver(now);
        Instant ended = ended().orElse(null);
        You you = database.sql("SELECT COUNT(*) AS matches, COUNT(DISTINCT met) AS opponents FROM " + PLAYED + " AS played WHERE who = :player")
                .param("season", season.number()).param("player", AccountService.key(player))
                .query((row, number) -> new You(row.getInt("matches"), row.getInt("opponents"))).single();
        return Optional.of(new View(season.number(), season.start(), season.end(), players(), season.players(), Season.MATCHES, Season.PLACE_MATCHES, Season.PLACE_OPPONENTS, Season.BADGES, ended, you,
                ended == null ? best() : places(season.number())));
    }

    /** The names of the first three in the last season that is over, the best first. Null for somebody who has deleted the account. */
    List<String> champions() { return champions; }

    /** Call it when an account has been deleted. */
    synchronized void forget() { champions = readChampions(); }

    private Optional<Instant> ended() {
        return database.sql("SELECT ended_at FROM season_end WHERE season = ?").param(season.number()).query((row, number) -> Instant.ofEpochSecond(row.getLong("ended_at"))).optional();
    }

    /** Those who have deleted their account are not counted, but their matches still count for the others. */
    private int players() {
        return database.sql("SELECT COUNT(*) FROM (SELECT who FROM " + PLAYED + " AS played JOIN account ON name_key = who GROUP BY who HAVING COUNT(*) >= :matches) AS playing")
                .param("season", season.number()).param("matches", Season.MATCHES).query(Integer.class).single();
    }

    private List<Place> best() {
        List<String> names = database.sql("SELECT account.name FROM (SELECT who, COUNT(*) AS matches, COUNT(DISTINCT met) AS opponents FROM " + PLAYED + " AS played GROUP BY who) AS counted"
                        + " JOIN account ON account.name_key = who JOIN rating ON rating.owner_key = who AND rating.kind = 'RANKED'"
                        + " WHERE matches >= :matches AND opponents >= :opponents ORDER BY rating.rating DESC, opponents DESC, matches DESC, who LIMIT :places")
                .param("season", season.number()).param("matches", Season.PLACE_MATCHES).param("opponents", Season.PLACE_OPPONENTS).param("places", Season.PLACES).query(String.class).list();
        return IntStream.range(0, names.size()).mapToObj(index -> new Place(index + 1, names.get(index))).toList();
    }

    private List<Place> places(int number) {
        return database.sql("SELECT place, name FROM season_place JOIN account ON name_key = owner_key WHERE season = ? ORDER BY place").param(number)
                .query((row, index) -> new Place(row.getInt("place"), row.getString("name"))).list();
    }

    private List<String> readChampions() {
        Integer last = database.sql("SELECT MAX(season) AS last FROM season_end").query((row, number) -> row.getInt("last")).single();
        String[] names = new String[Season.BADGES];
        for (Place place : places(last)) if (place.place() <= names.length) names[place.place() - 1] = place.name();
        return java.util.Collections.unmodifiableList(java.util.Arrays.asList(names));
    }
}
