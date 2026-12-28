package org.osswe.mtg.deck;

import org.osswe.mtg.deck.CubeLibrary.SavedCube;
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

/** The logged-in player's own cubes. The player always comes from the login, never from the request. */
@RestController
@RequestMapping("/api/cubes")
public class CubeController {
    record CubeToSave(String name, List<String> cards) {}

    private final CubeLibrary cubes;

    public CubeController(CubeLibrary cubes) { this.cubes = cubes; }

    @GetMapping
    List<SavedCube> all(Principal player) { return cubes.cubesOf(player.getName()); }

    @PostMapping
    SavedCube save(Principal player, @RequestBody CubeToSave cube) { return cubes.save(player.getName(), cube.name(), cube.cards()); }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(Principal player, @PathVariable UUID id) {
        return ResponseEntity.status(cubes.delete(player.getName(), id) ? HttpStatus.NO_CONTENT : HttpStatus.NOT_FOUND).build();
    }

    @ExceptionHandler
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> invalid(IllegalArgumentException invalid) { return Map.of("code", "INVALID_CUBE", "message", String.valueOf(invalid.getMessage())); }
}
