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
    record Registration(String name, String password) {
        /** Keeps the password out of logs. */
        @Override public String toString() { return "Registration[name=" + name + "]"; }
    }

    private final AccountService accounts;

    public AccountController(AccountService accounts) { this.accounts = accounts; }

    @GetMapping("/login")
    String loginPage() { return "forward:/login.html"; }

    /** What the server keeps, and how to report a security hole. */
    @GetMapping("/security")
    String securityPage() { return "forward:/security.html"; }

    /** The logged-in player; the name is null for a visitor. */
    @GetMapping("/api/account")
    @ResponseBody
    Map<String, String> account(Principal player) {
        return Collections.singletonMap("name", player == null ? null : player.getName());
    }

    @PostMapping(AttemptFilter.REGISTER)
    @ResponseBody
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, String> register(@RequestBody Registration registration) {
        return Map.of("name", accounts.register(registration.name(), registration.password()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalid(AccountService.InvalidAccount invalid) {
        HttpStatus status = invalid.code().equals("NAME_TAKEN") ? HttpStatus.CONFLICT : HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status).body(Map.of("code", invalid.code(), "message", invalid.getMessage()));
    }
}
