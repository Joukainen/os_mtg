package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.account.AttemptFilter;
import org.osswe.mtg.engine.GameRuleViolation;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.Map;

/** What ends all logins of a player: deleting the account with everything that belongs to it, and a new password. */
@RestController
class AccountChanges {
    record Request(String password) {
        /** Keeps the password out of logs. */
        @Override public String toString() { return "Request[]"; }
    }

    record NewPassword(String name, String code, String password) {
        @Override public String toString() { return "NewPassword[name=" + name + "]"; }
    }

    record Avatar(String avatar) {}

    private final AccountService accounts;
    private final GameLobby lobby;
    private final PlayerConnections connections;
    private final SessionRegistry sessions;
    private final ProblemReports reports;
    private final TrainingGames training;

    AccountChanges(AccountService accounts, GameLobby lobby, PlayerConnections connections, SessionRegistry sessions, ProblemReports reports, TrainingGames training) {
        this.accounts = accounts;
        this.lobby = lobby;
        this.connections = connections;
        this.sessions = sessions;
        this.reports = reports;
        this.training = training;
    }

    @PostMapping(AttemptFilter.DELETE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Principal principal, @RequestBody Request request) {
        String player = principal.getName();
        accounts.requirePassword(player, request.password());
        lobby.forget(player, () -> {
            // Somebody else can take the name afterwards, so nobody may still be logged in with it.
            endLogins(player);
            accounts.delete(player);
        });
        reports.deleteFrom(player);
        training.deleteFrom(player);
        connections.closeAll(player);
    }

    /** For a player who has lost the password. Whoever knew the old one is logged out. */
    @PostMapping(AttemptFilter.RESET)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reset(@RequestBody NewPassword request) {
        String player = accounts.reset(request.name(), request.code(), request.password());
        endLogins(player);
        connections.closeAll(player);
    }

    /** The login page has no connection to the lobby, so a new player's avatar comes this way. */
    @PostMapping("/api/account/avatar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void avatar(Principal player, @RequestBody Avatar request) {
        if (request.avatar() == null || !Profiles.AVATARS.contains(request.avatar())) throw new AccountService.InvalidAccount("INVALID_AVATAR", "There is no such avatar");
        lobby.changeAvatar(player.getName(), request.avatar());
    }

    private void endLogins(String player) {
        sessions.getAllPrincipals().stream().filter(other -> other instanceof UserDetails user && user.getUsername().equals(player))
                .flatMap(other -> sessions.getAllSessions(other, false).stream()).forEach(SessionInformation::expireNow);
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> busy(GameRuleViolation busy) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("code", "BUSY", "message", busy.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> wrong(AccountService.InvalidAccount wrong) {
        return ResponseEntity.status(wrong.code().equals("INVALID_PASSWORD") || wrong.code().equals("INVALID_AVATAR") ? HttpStatus.BAD_REQUEST : HttpStatus.FORBIDDEN).body(Map.of("code", wrong.code(), "message", wrong.getMessage()));
    }
}
