package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OwnCardsTest {
    private final OwnCards cards = new OwnCards(List.of("Åsa=Preacher=demon", "", "bo=Atog", "Bo=Clone=../secret", "Bo=Clone=missing", "Bo=Sol Ring=ring\r"),
            edition -> edition.equals("missing") ? new ClassPathResource("private/there-is-no-such-file") : new ByteArrayResource(edition.getBytes()));

    @Test
    void aCardBelongsToOnePlayer() {
        assertEquals(Map.of("Preacher", "demon"), cards.of("Åsa"));
        assertEquals(Map.of("Preacher", "demon"), cards.mine(() -> "åsa"), "names are the same in upper and lower case");
        assertEquals(Map.of("Sol Ring", "ring"), cards.of("bo"), "a line that is wrong, or without a painting, is left out");
        assertEquals(Map.of(), cards.of("Anna"));
    }

    @Test
    void onlyThePaintingsOfTheseCardsAreGiven() {
        var answer = cards.picture("demon");
        assertEquals(200, answer.getStatusCode().value());
        assertEquals("image/jpeg", String.valueOf(answer.getHeaders().getContentType()));
        assertTrue(answer.getHeaders().getCacheControl().contains("private"));
        for (String other : new String[] {"missing", "../secret", "preacher", ""}) assertEquals(404, cards.picture(other).getStatusCode().value(), other);
    }

    @Test
    void aServerWithoutThemHasNone() {
        assertEquals(Map.of(), OwnCards.NONE.of("Åsa"));
        assertEquals(404, OwnCards.NONE.picture("demon").getStatusCode().value());
    }
}
