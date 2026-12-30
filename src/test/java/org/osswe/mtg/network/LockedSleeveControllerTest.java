package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LockedSleeveControllerTest {
    @Test
    void onlyThePicturesOfLockedSleevesAreGiven() {
        LockedSleeveController sleeves = new LockedSleeveController(name -> new ByteArrayResource(name.getBytes()));
        var answer = sleeves.picture("tryllepapp");
        assertEquals(200, answer.getStatusCode().value());
        assertEquals("image/webp", String.valueOf(answer.getHeaders().getContentType()));
        for (String other : new String[] {"fire", "playmat", "../playmat", ""}) assertEquals(404, sleeves.picture(other).getStatusCode().value(), other);
    }

    @Test
    void aServerWithoutThePictureSaysSo() {
        assertEquals(404, new LockedSleeveController(name -> new ClassPathResource("private/there-is-no-such-file")).picture("tryllepapp").getStatusCode().value());
    }
}
