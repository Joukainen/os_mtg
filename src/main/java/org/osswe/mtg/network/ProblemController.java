package org.osswe.mtg.network;

import org.osswe.mtg.engine.GameRuleViolation;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.Map;

/** Receives problems that players report. The latest game of the player is added here, and nothing of it is sent back. */
@RestController
class ProblemController {
    record Problem(String text, String client) {}

    private final GameLobby lobby;
    private final ProblemReports reports;

    ProblemController(GameLobby lobby, ProblemReports reports) {
        this.lobby = lobby;
        this.reports = reports;
    }

    @PostMapping("/api/problem")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void report(Principal player, @RequestBody Problem problem) {
        reports.add(player.getName(), problem.text(), problem.client(), () -> lobby.roomOf(player.getName()).map(GameRoom::record).orElse(null));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> refused(GameRuleViolation refused) {
        return ResponseEntity.badRequest().body(Map.of("code", "REFUSED", "message", refused.getMessage()));
    }
}
