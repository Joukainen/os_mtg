package org.osswe.mtg.account;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;

/** Slows down guessing of passwords and mass registration. Attempts count before the password is checked. */
public final class AttemptFilter extends OncePerRequestFilter {
    public static final String LOGIN = "/login";
    public static final String REGISTER = "/api/account/register";
    public static final String CONFIRM = "/api/account/confirm";
    public static final String FORGOT = "/api/account/forgot";
    public static final String DELETE = "/api/account/delete";
    public static final String RESET = "/api/account/reset";

    private final AttemptLimiter addresses;
    private final AttemptLimiter names;
    private final AttemptLimiter registrations;
    private final AttemptLimiter allRegistrations;
    private final AttemptLimiter deletions;
    private final AttemptLimiter resets;
    private final AttemptLimiter confirmations;
    private final AttemptLimiter messages;

    public AttemptFilter(Clock clock) {
        addresses = new AttemptLimiter(100, Duration.ofMinutes(15), clock);
        names = new AttemptLimiter(10, Duration.ofMinutes(15), clock);
        registrations = new AttemptLimiter(20, Duration.ofHours(1), clock);
        // Also stops somebody who has many addresses.
        allRegistrations = new AttemptLimiter(200, Duration.ofHours(1), clock);
        deletions = new AttemptLimiter(10, Duration.ofMinutes(15), clock);
        resets = new AttemptLimiter(10, Duration.ofMinutes(15), clock);
        confirmations = new AttemptLimiter(10, Duration.ofMinutes(15), clock);
        messages = new AttemptLimiter(5, Duration.ofHours(1), clock);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean allowed = !request.getMethod().equals("POST") || switch (path) {
            case LOGIN -> addresses.allow(request.getRemoteAddr()) && names.allow(nameAndAddress(request));
            case REGISTER -> registrations.allow(request.getRemoteAddr()) && allRegistrations.allow("");
            // Somebody who finds an open browser must not be able to guess the password there.
            case DELETE -> deletions.allow(request.getRemoteAddr());
            // The codes have 8 characters of 31 kinds and are valid for half an hour.
            case CONFIRM -> confirmations.allow(request.getRemoteAddr());
            case FORGOT -> messages.allow(request.getRemoteAddr());
            case RESET -> resets.allow(request.getRemoteAddr());
            default -> true;
        };
        if (allowed) {
            chain.doFilter(request, response);
            return;
        }
        response.setStatus(429);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"code\":\"TOO_MANY_ATTEMPTS\",\"message\":\"Too many attempts. Try again later\"}");
    }

    /** Only failed logins count against a name. */
    public void loggedIn(HttpServletRequest request) { names.forget(nameAndAddress(request)); }

    /** The address is part of the key, so that a stranger cannot lock a player out. */
    private static String nameAndAddress(HttpServletRequest request) {
        String name = request.getParameter("username");
        return request.getRemoteAddr() + " " + (name == null ? "" : AccountService.key(name));
    }
}
