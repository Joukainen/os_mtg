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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * Cards with a painting that belongs to one player alone. It is only a look: the card has the same rules as every other card with its name. The opponent
 * sees the painting too, as on a real table. The paintings and the names of the players are in resources/private/playmat, which Git ignores,
 * so a server that is built without them has no such cards.
 */
@RestController
class OwnCards {
    static final OwnCards NONE = new OwnCards(List.of(), name -> null);

    /** The editions of each player, by the name of the card. The names of the players are in lower case. */
    private final Map<String, Map<String, String>> players = new HashMap<>();
    private final Function<String, Resource> pictures;

    @Autowired
    OwnCards() throws IOException { this(lines(new ClassPathResource("private/playmat/own-cards.txt")), edition -> new ClassPathResource("private/playmat/card-" + edition + ".jpg")); }

    /** @param lines each as player=card=edition, where the edition is the name of a painting. One without a painting is left out */
    OwnCards(List<String> lines, Function<String, Resource> pictures) {
        this.pictures = pictures;
        for (String line : lines) {
            String[] parts = line.strip().split("=");
            if (parts.length != 3 || !parts[2].matches("[a-z-]+")) continue;
            Resource picture = pictures.apply(parts[2]);
            if (picture != null && picture.exists()) players.computeIfAbsent(parts[0].toLowerCase(Locale.ROOT), any -> new HashMap<>()).put(parts[1], parts[2]);
        }
    }

    private static List<String> lines(Resource file) throws IOException { return file.exists() ? file.getContentAsString(StandardCharsets.UTF_8).lines().toList() : List.of(); }

    /** The editions that belong to the player, by the name of the card. Names are the same in upper and lower case, so nobody else can have one of these. */
    Map<String, String> of(String player) { return Map.copyOf(players.getOrDefault(player.toLowerCase(Locale.ROOT), Map.of())); }

    @GetMapping("/api/own-cards")
    Map<String, String> mine(Principal player) { return of(player.getName()); }

    /** For everybody who is logged in, since the opponent sees the card at the table. */
    @GetMapping("/api/own-cards/{edition}")
    ResponseEntity<Resource> picture(@PathVariable String edition) {
        if (players.values().stream().noneMatch(own -> own.containsValue(edition))) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate()).body(pictures.apply(edition));
    }
}
