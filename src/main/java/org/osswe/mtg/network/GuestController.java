package org.osswe.mtg.network;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.osswe.mtg.account.AttemptFilter;
import org.osswe.mtg.account.Guest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Lets somebody in without an account, to play against a robot. What a guest can do is decided in {@link SecurityConfiguration} and {@link GameCommandDispatcher}. */
@RestController
class GuestController {
    private final GameLobby lobby;
    private final HttpSessionSecurityContextRepository logins = new HttpSessionSecurityContextRepository();
    /** Goes on for as long as the server runs, so that two guests never get the same name. */
    private final AtomicInteger number = new AtomicInteger(1_000 + new SecureRandom().nextInt(8_000));

    GuestController(GameLobby lobby) { this.lobby = lobby; }

    /** Somebody who is logged in already stays the same. */
    @PostMapping(AttemptFilter.GUEST)
    ResponseEntity<Map<String, String>> enter(Principal player, HttpServletRequest request, HttpServletResponse response) {
        if (player != null) return ResponseEntity.noContent().build();
        if (!lobby.hasRoomForGuest()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("code", "FULL", "message", GameLobby.NO_ROOM_FOR_GUEST));
        }
        String name;
        // A game from before a restart can still have a guest from that time.
        do name = Guest.NAME + number.getAndIncrement(); while (lobby.roomOf(name).isPresent());
        UserDetails guest = User.withUsername(name).password("").roles(Guest.ROLE).build();
        // An address that somebody else knew before must not lead to this login.
        if (request.getSession(false) != null) request.changeSessionId();
        SecurityContext login = SecurityContextHolder.createEmptyContext();
        login.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(guest, null, guest.getAuthorities()));
        logins.saveContext(login, request, response);
        return ResponseEntity.noContent().build();
    }
}
