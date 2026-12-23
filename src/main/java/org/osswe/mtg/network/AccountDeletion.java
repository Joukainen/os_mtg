package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.account.AttemptFilter;
import org.osswe.mtg.engine.GameRuleViolation;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.Map;

/** Lets players delete their own account with everything that belongs to it. */
@RestController
class AccountDeletion {
    record Request(String password) {
        /** Keeps the password out of logs. */
        @Override public String toString() { return "Request[]"; }
    }

    private final AccountService accounts;
    private final GameLobby lobby;
    private final PlayerConnections connections;
    private final SessionRegistry sessions;

    AccountDeletion(AccountService accounts, GameLobby lobby, PlayerConnections connections, SessionRegistry sessions) {
        this.accounts = accounts;
        this.lobby = lobby;
        this.connections = connections;
        this.sessions = sessions;
    }

    @PostMapping(AttemptFilter.DELETE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Principal principal, @RequestBody Request request) {
        String player = principal.getName();
        accounts.requirePassword(player, request.password());
        lobby.forget(player, () -> {
            // Somebody else can take the name afterwards, so nobody may still be logged in with it.
            sessions.getAllPrincipals().stream().filter(other -> other instanceof org.springframework.security.core.userdetails.UserDetails user && user.getUsername().equals(player))
                    .flatMap(other -> sessions.getAllSessions(other, false).stream()).forEach(SessionInformation::expireNow);
            accounts.delete(player);
        });
        connections.closeAll(player);
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> busy(GameRuleViolation busy) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("code", "BUSY", "message", busy.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> wrong(AccountService.InvalidAccount wrong) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("code", wrong.code(), "message", wrong.getMessage()));
    }
}
