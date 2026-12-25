package org.osswe.mtg.network;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * The picture of the start page, a photo of the playmat of the owner of the server, for everybody who is logged in. It is in resources/private/playmat,
 * which Git ignores, so a server that is built without it has none, and the client shows a painting instead.
 */
@RestController
class StartPictureController {
    private final Resource picture;

    @Autowired
    StartPictureController() { this(new ClassPathResource("private/playmat/playmat-start.jpg")); }

    StartPictureController(Resource picture) { this.picture = picture; }

    @GetMapping("/api/start-picture")
    ResponseEntity<Resource> picture() {
        if (!picture.exists()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate()).body(picture);
    }
}
