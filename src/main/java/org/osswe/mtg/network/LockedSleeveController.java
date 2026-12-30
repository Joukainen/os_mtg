package org.osswe.mtg.network;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.function.Function;

/**
 * The pictures of the sleeves that belong to one player, for everybody who is logged in, since the opponent sees them at the table. A sleeve can have
 * a logo that is not ours to give away, so the pictures are in resources/private/playmat, which Git ignores. A server that is built without them has none.
 */
@RestController
class LockedSleeveController {
    private final Function<String, Resource> pictures;

    @Autowired
    LockedSleeveController() { this(name -> new ClassPathResource("private/playmat/sleeve-" + name + ".webp")); }

    LockedSleeveController(Function<String, Resource> pictures) { this.pictures = pictures; }

    @GetMapping("/api/locked-sleeves/{name}")
    ResponseEntity<Resource> picture(@PathVariable String name) {
        Resource picture = Profiles.LOCKED_SLEEVES.contains(name) ? pictures.apply(name) : null;
        if (picture == null || !picture.exists()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("image/webp")).cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate()).body(picture);
    }
}
