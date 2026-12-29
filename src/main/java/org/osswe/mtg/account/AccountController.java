package org.osswe.mtg.account;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Collections;
import java.util.Map;

/** The login page, and what it needs. Logging in and out is handled by Spring Security. */
@Controller
public class AccountController {
    record Confirmation(String name, String code) {
        @Override public String toString() { return "Confirmation[name=" + name + "]"; }
    }

    record Forgotten(String email) {
        @Override public String toString() { return "Forgotten[]"; }
    }

    record Address(String email, String password) {
        @Override public String toString() { return "Address[]"; }
    }

    record Code(String code) {
        @Override public String toString() { return "Code[]"; }
    }

    /** @param email null or empty for an account without one */
    record Registration(String name, String password, String email) {
        /** Keeps the password out of logs. */
        @Override public String toString() { return "Registration[name=" + name + "]"; }
    }

    private final EmailAccounts emails;

    public AccountController(EmailAccounts emails) { this.emails = emails; }

    @GetMapping("/login")
    String loginPage() { return "forward:/login.html"; }

    /** What the server keeps, and how to report a security hole. */
    @GetMapping("/security")
    String securityPage() { return "forward:/security.html"; }

    /** What new players ask about. */
    @GetMapping("/faq")
    String questionsPage() { return "forward:/faq.html"; }

    /** The logged-in player; the name is null for a visitor. */
    @GetMapping("/api/account")
    @ResponseBody
    Map<String, String> account(Principal player) {
        return Collections.singletonMap("name", player == null ? null : player.getName());
    }

    /** Whether ranked needs an email address on this server, and whether the logged-in player has one. */
    @GetMapping(AttemptFilter.ADDRESS)
    @ResponseBody
    Map<String, Boolean> email(Principal player) { return Map.of("used", emails.used(), "confirmed", player != null && emails.hasAddress(player.getName())); }

    /** Sends a code to the address. Says the same if it has an account already. */
    @PostMapping(AttemptFilter.ADDRESS)
    @ResponseStatus(HttpStatus.ACCEPTED)
    @ResponseBody
    void changeAddress(Principal player, @RequestBody Address address) { emails.beginAddress(player.getName(), address.password(), address.email()); }

    @PostMapping(AttemptFilter.CONFIRM_ADDRESS)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ResponseBody
    void confirmAddress(Principal player, @RequestBody Code code) { emails.confirmAddress(player.getName(), code.code()); }

    /** 201 when the account is made, and 202 when it waits for the code that was sent. */
    @PostMapping(AttemptFilter.REGISTER)
    ResponseEntity<Map<String, String>> register(@RequestBody Registration registration) {
        if (!emails.used() || registration.email() == null || registration.email().isBlank()) {
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("name", emails.registerWithout(registration.name(), registration.password())));
        }
        emails.begin(registration.name(), registration.password(), registration.email());
        return ResponseEntity.accepted().body(Map.of("name", registration.name().strip()));
    }

    @PostMapping(AttemptFilter.CONFIRM)
    @ResponseBody
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, String> confirm(@RequestBody Confirmation confirmation) { return Map.of("name", emails.confirm(confirmation.name(), confirmation.code())); }

    /** Says the same for every address, so that nobody can find out who has an account. */
    @PostMapping(AttemptFilter.FORGOT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ResponseBody
    void forgot(@RequestBody Forgotten forgotten) { emails.forgot(forgotten.email()); }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalid(AccountService.InvalidAccount invalid) {
        HttpStatus status = switch (invalid.code()) {
            case "NAME_TAKEN", "EMAIL_TAKEN" -> HttpStatus.CONFLICT;
            case "INVALID_CODE", "WRONG_PASSWORD" -> HttpStatus.FORBIDDEN;
            case "TOO_MANY_MESSAGES", "TOO_MANY_ACCOUNTS" -> HttpStatus.TOO_MANY_REQUESTS;
            case "CLOSED", "NOT_SENT" -> HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(Map.of("code", invalid.code(), "message", invalid.getMessage()));
    }
}
