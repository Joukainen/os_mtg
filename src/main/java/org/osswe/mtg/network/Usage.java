package org.osswe.mtg.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;

/**
 * Counts how much the server is used, for its owner to read with {@code deploy/osswe.sh}, and on the start page. Only numbers are stored, and never who played. The names of
 * today's players are kept in memory to count each of them once, so after a restart the number can be too low.
 */
@Component
class Usage {
    private static final Logger LOG = LoggerFactory.getLogger(Usage.class);

    /**
     * @param seen    those who have been online since the last time
     * @param online  how many are online now
     * @param games   games that are being played by somebody who is online
     * @param drafts  drafts that are going on with somebody who is online
     * @param started games that have started since the last time, each game of a match by itself
     */
    record Activity(Set<String> seen, int online, int games, int drafts, int started) {}

    private final GameLobby lobby;
    private final JdbcClient database;
    private final InstantSource time;
    private final Set<String> today = new HashSet<>();
    private LocalDate day;

    @Autowired
    Usage(GameLobby lobby, JdbcClient database) { this(lobby, database, InstantSource.system()); }

    Usage(GameLobby lobby, JdbcClient database, InstantSource time) {
        this.lobby = lobby;
        this.database = database;
        this.time = time;
        lobby.accounts(() -> database.sql("SELECT count(*) FROM account").query(Integer.class).single());
    }

    /** A new day begins at midnight UTC. */
    @Scheduled(fixedDelay = 30_000)
    synchronized void count() {
        Activity now = lobby.activity();
        Instant at = time.instant();
        LocalDate date = LocalDate.ofInstant(at, ZoneOffset.UTC);
        if (!date.equals(day)) today.clear();
        day = date;
        today.addAll(now.seen());
        try {
            database.sql("""
                            INSERT INTO usage_now (id, counted_at, online, games, drafts) VALUES (1, ?, ?, ?, ?)
                            ON CONFLICT (id) DO UPDATE SET counted_at = excluded.counted_at, online = excluded.online, games = excluded.games, drafts = excluded.drafts""")
                    .params(at.getEpochSecond(), now.online(), now.games(), now.drafts()).update();
            if (today.isEmpty() && now.started() == 0) return;
            database.sql("""
                            INSERT INTO usage_day (day, players, most_online, games) VALUES (?, ?, ?, ?)
                            ON CONFLICT (day) DO UPDATE SET players = max(players, excluded.players), most_online = max(most_online, excluded.most_online),
                                games = games + excluded.games""")
                    .params(date.toString(), today.size(), now.online(), now.started()).update();
        } catch (RuntimeException failure) {
            LOG.error("The use of the server could not be counted", failure);
        }
    }
}
