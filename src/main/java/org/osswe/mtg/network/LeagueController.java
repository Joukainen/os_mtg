package org.osswe.mtg.network;

import org.osswe.mtg.account.Guest;
import org.osswe.mtg.engine.GameRuleViolation;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.time.Instant;
import java.util.Map;

/** Shows the league to a player, who can sign up for the next one. No content when there is none, and for a guest. */
@RestController
class LeagueController {
    /** The note and the deck are null when they are not changed. The deck is needed to sign up.
     *  @param month which league a changed deck is for, like 2027-02 */
    record Entry(String note, Leagues.Registered deck, String month) {}

    record Time(String opponent, Instant time) {}

    private final Leagues leagues;

    LeagueController(Leagues leagues) { this.leagues = leagues; }

    @GetMapping("/api/league")
    ResponseEntity<Leagues.View> league(Principal player) {
        if (Guest.isGuest(player.getName())) return ResponseEntity.noContent().build();
        return leagues.view(player.getName(), Instant.now()).map(view -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view)).orElse(ResponseEntity.noContent().build());
    }

    @PostMapping("/api/league")
    ResponseEntity<Leagues.View> signUp(Principal player, @RequestBody Entry entry) {
        requireAccount(player);
        leagues.signUp(player.getName(), entry.note(), entry.deck(), Instant.now());
        return league(player);
    }

    @PutMapping("/api/league")
    ResponseEntity<Leagues.View> change(Principal player, @RequestBody Entry entry) {
        requireAccount(player);
        if (entry.deck() != null) leagues.changeDeck(player.getName(), entry.month(), entry.deck(), Instant.now());
        if (entry.note() != null) leagues.note(player.getName(), entry.note());
        return league(player);
    }

    @DeleteMapping("/api/league")
    ResponseEntity<Leagues.View> withdraw(Principal player) {
        requireAccount(player);
        leagues.withdraw(player.getName(), Instant.now());
        return league(player);
    }

    /** Suggests when to play, or says yes to the time that the opponent has suggested. */
    @PostMapping("/api/league/time")
    ResponseEntity<Leagues.View> suggest(Principal player, @RequestBody Time time) {
        requireAccount(player);
        if (time.opponent() == null || time.time() == null) throw new GameRuleViolation("Choose a time");
        leagues.suggest(player.getName(), time.opponent(), time.time(), Instant.now());
        return league(player);
    }

    private static void requireAccount(Principal player) { if (Guest.isGuest(player.getName())) throw new GameRuleViolation("You need an account to play in the league"); }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> refused(GameRuleViolation refused) { return ResponseEntity.badRequest().body(Map.of("message", refused.getMessage())); }
}
