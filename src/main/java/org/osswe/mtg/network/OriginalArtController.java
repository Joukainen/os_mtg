package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;

/** Lets the owner of the server turn the pictures of the printed cards on and off for everybody. To everybody else it looks as if there is no such page. */
@RestController
class OriginalArtController {
    record Choice(boolean on) {}

    private final OriginalArt art;
    private final String owner;

    OriginalArtController(OriginalArt art, @Value("${os-swe.owner}") String owner) {
        this.art = art;
        this.owner = owner.strip();
    }

    @GetMapping("/api/original-art")
    ResponseEntity<Choice> isOn(Principal asks) {
        return isOwner(asks) ? ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Choice(art.isOn())) : ResponseEntity.notFound().build();
    }

    @PutMapping("/api/original-art")
    ResponseEntity<Choice> turn(Principal asks, @RequestBody Choice choice) {
        if (!isOwner(asks)) return ResponseEntity.notFound().build();
        art.turn(choice.on());
        return isOn(asks);
    }

    private boolean isOwner(Principal asks) { return !owner.isEmpty() && AccountService.key(owner).equals(AccountService.key(asks.getName())); }
}
