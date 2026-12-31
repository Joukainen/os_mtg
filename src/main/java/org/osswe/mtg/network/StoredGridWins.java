package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Keeps them in the same file as the accounts. */
@Component
class StoredGridWins implements GridWins {
    private final JdbcClient database;

    StoredGridWins(JdbcClient database) { this.database = database; }

    @Override
    public void add(String player, UUID draft, Instant when) {
        database.sql("INSERT INTO grid_win (owner_key, draft_id, won_at) VALUES (?, ?, ?) ON CONFLICT (owner_key, draft_id) DO NOTHING")
                .params(AccountService.key(player), draft.toString(), when.getEpochSecond()).update();
    }

    @Override
    public List<Instant> of(String player) {
        return database.sql("SELECT won_at FROM grid_win WHERE owner_key = ? ORDER BY won_at").param(AccountService.key(player))
                .query((row, number) -> Instant.ofEpochSecond(row.getLong("won_at"))).list();
    }
}
