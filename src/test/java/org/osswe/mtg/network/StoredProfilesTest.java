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
        assertEquals(new Profile(null, null, false), profiles.of("Nobody"));
        profiles.save("Åsa", new Profile("Göteborg OS", "dawnfist", true));
        assertEquals(new Profile("Göteborg OS", "dawnfist", true), profiles.of("Åsa"));
        profiles.save("Åsa", new Profile(null, Profiles.SPELLSLINGER, false));
        assertEquals(Profiles.SPELLSLINGER, profiles.of("Åsa").avatar(), "The owner of a robot keeps its picture after a restart");
        profiles.save("Åsa", new Profile(null, null, "lmc", false));
        assertEquals("lmc", profiles.of("Åsa").sleeve());
        profiles.save("Åsa", new Profile("  ", null, false));
        assertEquals(new Profile(null, null, false), profiles.of("Åsa"));
    }

    @Test
    void everyAvatarHasAPictureAndNoOthersAreAllowed() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new Profile(null, "../secret", false));
        assertTrue(java.util.Collections.disjoint(Profiles.AVATARS, Profiles.OF_ROBOTS), "They belong to the robots");
        for (String avatar : java.util.stream.Stream.concat(Profiles.AVATARS.stream(), Profiles.OF_ROBOTS.stream()).toList()) {
            try (var picture = getClass().getResourceAsStream("/static/avatars/" + avatar + ".webp")) {
                assertEquals("WEBP", new String(picture.readAllBytes(), 8, 4, java.nio.charset.StandardCharsets.US_ASCII), avatar);
            }
        }
    }

    @Test
    void everySleeveHasAPictureAndNoOthersAreAllowed() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new Profile(null, null, "../secret", false));
        for (String sleeve : Profiles.SLEEVES) {
            try (var picture = getClass().getResourceAsStream("/static/img/sleeves/" + sleeve + ".webp")) {
                assertEquals("WEBP", new String(picture.readAllBytes(), 8, 4, java.nio.charset.StandardCharsets.US_ASCII), sleeve);
            }
        }
    }

    @Test
    void aLockedSleeveBelongsToTheFirstWhoUnlocksIt() {
        assertTrue(profiles.unlocked("Åsa").isEmpty());
        assertTrue(profiles.unlock("Åsa", "tryllepapp"));
        assertTrue(profiles.unlock("åsa", "tryllepapp"), "It is the same player");
        assertFalse(profiles.unlock("Bo", "tryllepapp"));
        assertEquals(java.util.List.of("tryllepapp"), profiles.unlocked("Åsa"));
        assertTrue(profiles.unlocked("Bo").isEmpty());
    }

    @Test
    void anAffiliationCannotImitateAnotherNameOrBreakTheList() {
        for (String wrong : new String[] {"a]Bo [b", "<b>x</b>", "two  spaces", "Раша", "12345678901234567", "a\nb", "a\u202Eb"}) {
            assertThrows(IllegalArgumentException.class, () -> new Profile(wrong, null, false), wrong);
        }
        assertEquals("N.E. '94", new Profile(" N.E. '94 ", null, false).affiliation());
    }
}
