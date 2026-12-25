package org.osswe.mtg.network;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Duration;
import java.util.List;

/**
 * A photo of a real playmat, as a table for the few who own one. The picture and the names of the players are in resources/private/playmat,
 * which Git ignores, so a server that is built without them has no such table.
 */
@RestController
class PlaymatController {
    private final List<String> players;
    private final Resource picture, startPicture;

    @Autowired
    PlaymatController() throws IOException { this(new ClassPathResource("private/playmat/players.txt"), new ClassPathResource("private/playmat/playmat.jpg"),
            new ClassPathResource("private/playmat/playmat-start.jpg")); }

    /**
     * @param players a text file with the name of one player on each line
     * @param startPicture the same photo for the start page, with the greeting to the opponent turned towards the reader. It can be missing.
     */
    PlaymatController(Resource players, Resource picture, Resource startPicture) throws IOException {
        this.players = players.exists() && picture.exists()
                ? players.getContentAsString(StandardCharsets.UTF_8).lines().map(String::strip).filter(name -> !name.isEmpty()).toList() : List.of();
        this.picture = picture;
        this.startPicture = startPicture.exists() ? startPicture : picture;
    }

    /** The names of the tables that only this player can choose, besides those everybody has. */
    @GetMapping("/api/playmats")
    List<String> tables(Principal player) { return owns(player) ? List.of("playmat") : List.of(); }

    /** To everybody else it looks as if there is no picture. */
    @GetMapping("/api/playmats/playmat")
    ResponseEntity<Resource> picture(Principal player) { return toOwner(player, picture); }

    @GetMapping("/api/playmats/playmat/start")
    ResponseEntity<Resource> startPicture(Principal player) { return toOwner(player, startPicture); }

    private ResponseEntity<Resource> toOwner(Principal player, Resource picture) {
        if (!owns(player)) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate()).body(picture);
    }

    /** Names are the same in upper and lower case, so nobody else can have one of these. */
    private boolean owns(Principal player) { return players.stream().anyMatch(player.getName()::equalsIgnoreCase); }
}
