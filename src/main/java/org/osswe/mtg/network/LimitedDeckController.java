package org.osswe.mtg.network;

import org.osswe.mtg.deck.LimitedLibrary;
import org.osswe.mtg.deck.LimitedLibrary.LimitedDeck;
import org.osswe.mtg.engine.GameRuleViolation;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The logged-in player's decks from drafts. The player always comes from the login, and the cards of a new deck from the draft table. */
@RestController
@RequestMapping("/api/decks/limited")
class LimitedDeckController {
    record Name(String name) {}

    record Change(String name, Map<String, Integer> main) {}

    private final LimitedLibrary decks;
    private final GameLobby lobby;

    LimitedDeckController(LimitedLibrary decks, GameLobby lobby) {
        this.decks = decks;
        this.lobby = lobby;
    }

    @GetMapping
    List<LimitedDeck> all(Principal player) { return decks.decksOf(player.getName()); }

    /** Keeps the deck that the player has made at the table where they sit. */
    @PostMapping("/from-draft")
    LimitedDeck keep(Principal player, @RequestBody Name name) {
        GameLobby.Drafted drafted = lobby.drafted(player.getName());
        return decks.keep(player.getName(), drafted.draft(), name.name(), drafted.deck());
    }

    @PostMapping("/{id}")
    LimitedDeck change(Principal player, @PathVariable UUID id, @RequestBody Change change) { return decks.change(player.getName(), id, change.name(), change.main()); }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(Principal player, @PathVariable UUID id) {
        return ResponseEntity.status(decks.delete(player.getName(), id) ? HttpStatus.NO_CONTENT : HttpStatus.NOT_FOUND).build();
    }

    @ExceptionHandler({IllegalArgumentException.class, GameRuleViolation.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> invalid(RuntimeException invalid) { return Map.of("code", "INVALID_DECK", "message", String.valueOf(invalid.getMessage())); }
}
