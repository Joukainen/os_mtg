package org.osswe.mtg.network;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.time.Instant;

/** Tells a player how the season goes. No content when there is none. */
@RestController
class SeasonController {
    private final Seasons seasons;

    SeasonController(Seasons seasons) { this.seasons = seasons; }

    @GetMapping("/api/season")
    ResponseEntity<Seasons.View> season(Principal player) {
        return seasons.view(player.getName(), Instant.now()).map(view -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view)).orElse(ResponseEntity.noContent().build());
    }
}
