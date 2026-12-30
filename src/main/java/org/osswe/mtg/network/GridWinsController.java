package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.time.Instant;
import java.util.List;

/** Lets the owner of the server check somebody who says that they have beaten the robot, one name at a time. */
@RestController
class GridWinsController {
    /** @param wins when they were won, the oldest first */
    record Answer(String player, int needed, List<Instant> wins) {}

    private final GridWins wins;
    private final String owner;

    GridWinsController(GridWins wins, @Value("${os-swe.owner}") String owner) {
        this.wins = wins;
        this.owner = owner.strip();
    }

    /** To everybody else it looks as if there is no such page. */
    @GetMapping("/api/grid-wins")
    ResponseEntity<Answer> of(Principal asks, @RequestParam String player) {
        if (owner.isEmpty() || !AccountService.key(owner).equals(AccountService.key(asks.getName()))) return ResponseEntity.notFound().build();
        String name = player.strip();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Answer(name, GridWins.NEEDED, wins.of(name)));
    }
}
