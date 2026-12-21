package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Keeps the profiles in the same file as the accounts. */
@Component
class StoredProfiles implements Profiles {
    private final JdbcClient database;

    StoredProfiles(JdbcClient database) { this.database = database; }

    @Override
    public Profile of(String player) {
        return database.sql("SELECT affiliation, hidden FROM profile WHERE owner_key = ?").param(AccountService.key(player))
                .query((row, number) -> new Profile(row.getString("affiliation"), row.getBoolean("hidden")))
                .optional().orElse(new Profile(null, false));
    }

    @Override
    public void save(String player, Profile profile) {
        database.sql("""
                        INSERT INTO profile (owner_key, affiliation, hidden) VALUES (?, ?, ?)
                        ON CONFLICT (owner_key) DO UPDATE SET affiliation = excluded.affiliation, hidden = excluded.hidden""")
                .params(AccountService.key(player), profile.affiliation(), profile.hidden()).update();
    }
}
