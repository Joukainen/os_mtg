package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.List;

/** Keeps the profiles in the same file as the accounts. */
@Component
class StoredProfiles implements Profiles {
    private final JdbcClient database;

    StoredProfiles(JdbcClient database) { this.database = database; }

    @Override
    public Profile of(String player) {
        // A picture that is no longer there is like none.
        String avatar = database.sql("SELECT avatar FROM avatar WHERE owner_key = ?").param(AccountService.key(player))
                .query(String.class).optional().filter(name -> AVATARS.contains(name) || OF_ROBOTS.contains(name)).orElse(null);
        String sleeve = database.sql("SELECT sleeve FROM sleeve WHERE owner_key = ?").param(AccountService.key(player))
                .query(String.class).optional().filter(name -> SLEEVES.contains(name) || LOCKED_SLEEVES.contains(name)).orElse(null);
        return database.sql("SELECT affiliation, hidden FROM profile WHERE owner_key = ?").param(AccountService.key(player))
                .query((row, number) -> new Profile(row.getString("affiliation"), avatar, sleeve, row.getBoolean("hidden")))
                .optional().orElse(new Profile(null, avatar, sleeve, false));
    }

    @Override
    public void save(String player, Profile profile) {
        database.sql("""
                        INSERT INTO profile (owner_key, affiliation, hidden) VALUES (?, ?, ?)
                        ON CONFLICT (owner_key) DO UPDATE SET affiliation = excluded.affiliation, hidden = excluded.hidden""")
                .params(AccountService.key(player), profile.affiliation(), profile.hidden()).update();
        if (profile.avatar() == null) {
            database.sql("DELETE FROM avatar WHERE owner_key = ?").param(AccountService.key(player)).update();
        } else {
            database.sql("INSERT INTO avatar (owner_key, avatar) VALUES (?, ?) ON CONFLICT (owner_key) DO UPDATE SET avatar = excluded.avatar")
                    .params(AccountService.key(player), profile.avatar()).update();
        }
        if (profile.sleeve() == null) {
            database.sql("DELETE FROM sleeve WHERE owner_key = ?").param(AccountService.key(player)).update();
        } else {
            database.sql("INSERT INTO sleeve (owner_key, sleeve) VALUES (?, ?) ON CONFLICT (owner_key) DO UPDATE SET sleeve = excluded.sleeve")
                    .params(AccountService.key(player), profile.sleeve()).update();
        }
    }

    @Override
    public List<String> unlocked(String player) {
        List<String> own = database.sql("SELECT sleeve FROM unlocked_sleeve WHERE owner_key = ?").param(AccountService.key(player)).query(String.class).list();
        return LOCKED_SLEEVES.stream().filter(own::contains).toList();
    }

    @Override
    public boolean unlock(String player, String sleeve) {
        database.sql("INSERT INTO unlocked_sleeve (sleeve, owner_key) VALUES (?, ?) ON CONFLICT (sleeve) DO NOTHING").params(sleeve, AccountService.key(player)).update();
        return unlocked(player).contains(sleeve);
    }
}
