package org.osswe.mtg.deck;

import org.osswe.mtg.deck.DeckLibrary.SavedDeck;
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
import java.util.Map;
import java.util.UUID;

/** Decks from one player to another. Who sends and who receives always comes from the login. */
@RestController
@RequestMapping("/api/decks/sent")
public class SentDeckController {
    record DeckToSend(String to, UUID deck, String text) {}

    record Block(String player, boolean blocked) {}

    private final SentDecks sent;

    public SentDeckController(SentDecks sent) { this.sent = sent; }

    @GetMapping
    SentDecks.Mail mail(Principal player) { return sent.mailOf(player.getName()); }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void send(Principal player, @RequestBody DeckToSend deck) { sent.send(player.getName(), deck.to(), deck.deck(), deck.text()); }

    @PostMapping("/{id}/keep")
    SavedDeck keep(Principal player, @PathVariable UUID id) { return sent.keep(player.getName(), id); }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> throwAway(Principal player, @PathVariable UUID id) {
        return ResponseEntity.status(sent.throwAway(player.getName(), id) ? HttpStatus.NO_CONTENT : HttpStatus.NOT_FOUND).build();
    }

    @PostMapping("/block")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void block(Principal player, @RequestBody Block request) {
        if (request.blocked()) sent.block(player.getName(), request.player()); else sent.unblock(player.getName(), request.player());
    }

    @ExceptionHandler
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> refused(IllegalArgumentException refused) { return Map.of("code", "REFUSED", "message", refused.getMessage() + "."); }
}
