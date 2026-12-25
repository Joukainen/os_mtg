package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StartPictureControllerTest {
    @Test
    void thePictureIsOnlyKeptByTheBrowserOfThePlayer() {
        Resource picture = new ByteArrayResource(new byte[]{1, 2, 3});
        var answer = new StartPictureController(picture).picture();
        assertSame(picture, answer.getBody());
        assertTrue(answer.getHeaders().getCacheControl().contains("private"));
    }

    @Test
    void aServerWithoutThePictureHasNone() {
        var answer = new StartPictureController(new ClassPathResource("private/there-is-no-such-file")).picture();
        assertEquals(HttpStatus.NOT_FOUND, answer.getStatusCode());
        assertNull(answer.getBody());
    }
}
