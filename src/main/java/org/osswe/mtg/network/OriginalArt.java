package org.osswe.mtg.network;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Whether players may choose the pictures of the printed cards. They are not on this server: the browser of a player who has chosen them gets them
 * from Scryfall. The owner can turn it off for everybody at once, also in the games that go on, and it stays off when the server starts again.
 */
@Component
class OriginalArt {
    static final String SOURCE = "https://cards.scryfall.io";

    private final JdbcClient database;
    private volatile boolean on;

    /** @param atFirst what counts until the owner has chosen */
    OriginalArt(JdbcClient database, @Value("${os-swe.original-art}") boolean atFirst) {
        this.database = database;
        on = database.sql("SELECT chosen FROM owner_choice WHERE name = 'original-art'").query(Integer.class).optional().map(chosen -> chosen == 1).orElse(atFirst);
    }

    boolean isOn() { return on; }

    synchronized void turn(boolean wanted) {
        // It stops now, also if it cannot be written down.
        if (!wanted) on = false;
        database.sql("INSERT INTO owner_choice (name, chosen) VALUES ('original-art', ?) ON CONFLICT (name) DO UPDATE SET chosen = excluded.chosen").param(wanted ? 1 : 0).update();
        on = wanted;
    }
}
