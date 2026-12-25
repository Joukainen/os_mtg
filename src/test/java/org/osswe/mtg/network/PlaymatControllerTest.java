package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaymatControllerTest {
    private static final Resource PICTURE = new ByteArrayResource(new byte[]{1, 2, 3});
    private static final Resource START_PICTURE = new ByteArrayResource(new byte[]{4, 5, 6});
    private static final Resource MISSING = new ClassPathResource("private/there-is-no-such-file");

    @Test
    void onlyThoseWhoOwnThePlaymatGetIt() throws Exception {
        PlaymatController playmats = new PlaymatController(names("Anna\r\n\n  Bo  \n"), PICTURE, START_PICTURE);
        for (String owner : List.of("Anna", "anna", "Bo")) {
            assertEquals(List.of("playmat"), playmats.tables(player(owner)), owner);
            assertSame(PICTURE, playmats.picture(player(owner)).getBody(), owner);
            assertSame(START_PICTURE, playmats.startPicture(player(owner)).getBody(), owner);
            assertTrue(playmats.picture(player(owner)).getHeaders().getCacheControl().contains("private"));
        }
        for (String other : List.of("Cilla", "Ann", "Anna Bo", "Bo\n")) {
            assertEquals(List.of(), playmats.tables(player(other)), other);
            assertEquals(HttpStatus.NOT_FOUND, playmats.picture(player(other)).getStatusCode(), other);
            assertNull(playmats.picture(player(other)).getBody(), other);
            assertEquals(HttpStatus.NOT_FOUND, playmats.startPicture(player(other)).getStatusCode(), other);
            assertNull(playmats.startPicture(player(other)).getBody(), other);
        }
    }

    @Test
    void withoutTheFilesNobodyHasSuchATable() throws Exception {
        assertEquals(List.of(), new PlaymatController(MISSING, PICTURE, START_PICTURE).tables(player("Anna")));
        assertEquals(List.of(), new PlaymatController(names("Anna"), MISSING, START_PICTURE).tables(player("Anna")));
        assertEquals(HttpStatus.NOT_FOUND, new PlaymatController(names("Anna"), MISSING, START_PICTURE).picture(player("Anna")).getStatusCode());
    }

    @Test
    void theStartPageUsesTheTableWhenItHasNoPictureOfItsOwn() throws Exception {
        assertSame(PICTURE, new PlaymatController(names("Anna"), PICTURE, MISSING).startPicture(player("Anna")).getBody());
    }

    private static Resource names(String text) { return new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8)); }

    private static Principal player(String name) { return () -> name; }
}
