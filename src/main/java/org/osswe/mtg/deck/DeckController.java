package org.osswe.mtg.deck;

import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.deck.DeckLibrary.SavedDeck;
import org.osswe.mtg.deck.DeckLibrary.SharedDeck;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import java.util.Set;
import java.util.UUID;

/** The logged-in player's own decks, and the decks that are shared with everyone. The player always comes from the login, never from the request. */
@RestController
@RequestMapping("/api/decks")
public class DeckController {
    record DeckToSave(String name, Map<String, Integer> main, Map<String, Integer> sideboard) {}

    /** @param maximumPoints 0 for rules without points */
    record RulesetView(Ruleset id, String title, Set<String> banned, Set<String> restricted, Map<String, Integer> points, int maximumPoints, boolean manaBurn, String source) {}

    private final DeckLibrary decks;

    public DeckController(DeckLibrary decks) { this.decks = decks; }

    @GetMapping
    List<SavedDeck> all(Principal player) { return decks.decksOf(player.getName()); }

    @GetMapping("/shared")
    List<SharedDeck> shared(Principal player) { return decks.sharedDecks(player.getName()); }

    @GetMapping("/rulesets")
    List<RulesetView> rulesets(Principal player) {
        return decks.rulesets(player.getName()).stream().map(rules -> new RulesetView(rules, rules.title(), rules.banned(), rules.restricted(), rules.points(), rules.maximumPoints(), rules.manaBurn(), rules.source())).toList();
    }

    /** What the page shows of the cards that are only for Premodern. It is not among the files that everybody can fetch, because it may be open for some players only. */
    @GetMapping("/premodern-cards")
    ResponseEntity<Resource> premodernCards(Principal player) {
        if (!decks.rulesets(player.getName()).contains(Ruleset.PREMODERN)) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(new ClassPathResource("/cards/premodern-cards.json"));
    }

    @PostMapping
    SavedDeck save(Principal player, @RequestBody DeckToSave deck) {
        return decks.save(player.getName(), deck.name(), deck.main(), deck.sideboard());
    }

    /** Keeps what the player changes between the games of a match with this deck, instead of what was kept before. */
    @PostMapping("/{id}/plans")
    ResponseEntity<SavedDeck> plan(Principal player, @PathVariable UUID id, @RequestBody List<DeckLibrary.Plan> plans) {
        return ResponseEntity.of(decks.plan(player.getName(), id, plans));
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(Principal player, @PathVariable UUID id) {
        return ResponseEntity.status(decks.delete(player.getName(), id) ? HttpStatus.NO_CONTENT : HttpStatus.NOT_FOUND).build();
    }

    @ExceptionHandler
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> invalid(IllegalArgumentException invalid) { return Map.of("code", "INVALID_DECK", "message", String.valueOf(invalid.getMessage())); }
}
