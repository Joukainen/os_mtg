package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.network.Profiles.Profile;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

/** Uses the real database in memory. */
@SpringBootTest
class StoredProfilesTest {
    @Autowired private Profiles profiles;

    @Test
    void aProfileIsKeptAndCanBeChanged() {
        assertEquals(new Profile(null, false), profiles.of("Nobody"));
        profiles.save("Åsa", new Profile("Göteborg OS", true));
        assertEquals(new Profile("Göteborg OS", true), profiles.of("Åsa"));
        profiles.save("Åsa", new Profile("  ", false));
        assertEquals(new Profile(null, false), profiles.of("Åsa"));
    }

    @Test
    void anAffiliationCannotImitateAnotherNameOrBreakTheList() {
        for (String wrong : new String[] {"a]Bo [b", "<b>x</b>", "two  spaces", "Раша", "12345678901234567", "a\nb", "a\u202Eb"}) {
            assertThrows(IllegalArgumentException.class, () -> new Profile(wrong, false), wrong);
        }
        assertEquals("N.E. '94", new Profile(" N.E. '94 ", false).affiliation());
    }
}
