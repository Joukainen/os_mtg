package org.osswe.mtg.network;

import org.osswe.mtg.engine.GameRuleViolation;
import org.osswe.mtg.account.AccountService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;
import java.util.Map;

/**
 * Receives problems that players report. The latest game of the player is added here, and nothing of it is sent back. The owner of the server can
 * read who wrote what, but not the game: the owner plays here too, and may meet one of those players in the next match.
 */
@RestController
class ProblemController {
    /** @param toldOfClaude whether the client has told the player that Claude reads the reports too; null from the clients before 2026-12-30 */
    record Problem(String text, String client, Boolean toldOfClaude) {}

    record Problems(List<ProblemReports.Words> problems) {}

    private final GameLobby lobby;
    private final ProblemReports reports;
    private final String owner;

    ProblemController(GameLobby lobby, ProblemReports reports, @Value("${os-swe.owner}") String owner) {
        this.lobby = lobby;
        this.reports = reports;
        this.owner = owner.strip();
    }

    @PostMapping("/api/problem")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void report(Principal player, @RequestBody Problem problem) {
        reports.add(player.getName(), problem.text(), problem.client(), Boolean.TRUE.equals(problem.toldOfClaude()), () -> lobby.roomOf(player.getName()).map(GameRoom::record).orElse(null));
    }

    /** To everybody else it looks as if there is no such page. */
    @GetMapping("/api/problems")
    ResponseEntity<Problems> read(Principal player) {
        if (owner.isEmpty() || !AccountService.key(owner).equals(AccountService.key(player.getName()))) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Problems(reports.latest()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> refused(GameRuleViolation refused) {
        return ResponseEntity.badRequest().body(Map.of("code", "REFUSED", "message", refused.getMessage()));
    }
}
