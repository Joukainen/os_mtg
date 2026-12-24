package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.List;

/** Keeps the ratings in the same file as the accounts. */
@Component
class StoredRatings implements Ratings {
    private final JdbcClient database;

    StoredRatings(JdbcClient database) { this.database = database; }

    @Override
    public Rating of(String player, Rating.Kind kind) {
        return database.sql("SELECT rating, wins, losses, draws FROM rating WHERE owner_key = ? AND kind = ?").params(AccountService.key(player), kind.name())
                .query((row, number) -> new Rating(row.getInt("rating"), row.getInt("wins"), row.getInt("losses"), row.getInt("draws")))
                .optional().orElse(Rating.NEW);
    }

    /** One statement, so that both are saved or none. */
    @Override
    public void save(Rating.Kind kind, String one, Rating ofOne, String two, Rating ofTwo) {
        database.sql("""
                        INSERT INTO rating (owner_key, kind, rating, wins, losses, draws) VALUES (?, ?, ?, ?, ?, ?), (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (owner_key, kind) DO UPDATE SET rating = excluded.rating, wins = excluded.wins, losses = excluded.losses, draws = excluded.draws""")
                .params(AccountService.key(one), kind.name(), ofOne.rating(), ofOne.wins(), ofOne.losses(), ofOne.draws(),
                        AccountService.key(two), kind.name(), ofTwo.rating(), ofTwo.wins(), ofTwo.losses(), ofTwo.draws()).update();
    }

    @Override
    public List<String> best() {
        return database.sql("SELECT owner_key FROM rating WHERE kind = 'RANKED' AND rating >= ? AND wins + losses + draws >= ? ORDER BY rating DESC, owner_key LIMIT ?")
                .params(Rating.RUBY, Rating.PLACEMENT, Rating.MOXEN).query(String.class).list();
    }
}
