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
        profiles.save("Åsa", new Profile("  ", null, false));
        assertEquals(new Profile(null, null, false), profiles.of("Åsa"));
    }

    @Test
    void everyAvatarHasAPictureAndNoOthersAreAllowed() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new Profile(null, "../secret", false));
        assertFalse(Profiles.AVATARS.contains(Profiles.GRID_KEEPER), "It belongs to a robot");
        for (String avatar : java.util.stream.Stream.concat(Profiles.AVATARS.stream(), java.util.stream.Stream.of(Profiles.GRID_KEEPER)).toList()) {
            try (var picture = getClass().getResourceAsStream("/static/avatars/" + avatar + ".webp")) {
                assertEquals("WEBP", new String(picture.readAllBytes(), 8, 4, java.nio.charset.StandardCharsets.US_ASCII), avatar);
            }
        }
    }

    @Test
    void anAffiliationCannotImitateAnotherNameOrBreakTheList() {
        for (String wrong : new String[] {"a]Bo [b", "<b>x</b>", "two  spaces", "Раша", "12345678901234567", "a\nb", "a\u202Eb"}) {
            assertThrows(IllegalArgumentException.class, () -> new Profile(wrong, null, false), wrong);
        }
        assertEquals("N.E. '94", new Profile(" N.E. '94 ", null, false).affiliation());
    }
}
