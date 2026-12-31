package org.osswe.mtg.account;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** Slows down guessing of passwords and mass registration. Attempts count before the password is checked. */
public final class AttemptFilter extends OncePerRequestFilter {
    public static final String LOGIN = "/login";
    public static final String REGISTER = "/api/account/register";
    public static final String CONFIRM = "/api/account/confirm";
    public static final String FORGOT = "/api/account/forgot";
    public static final String DELETE = "/api/account/delete";
    public static final String RESET = "/api/account/reset";
    public static final String GUEST = "/api/guest";

    /** The same matching as in the rest of Spring, so that no other way to write an address, such as "/%6Cogin", gets past the limits. */
    private static final List<Map.Entry<String, PathPatternRequestMatcher>> LIMITED = Stream.of(LOGIN, REGISTER, CONFIRM, FORGOT, DELETE, RESET, GUEST)
            .map(path -> Map.entry(path, PathPatternRequestMatcher.pathPattern(HttpMethod.POST, path))).toList();
    /** Longer than any name can be. */
    private static final int LONGEST_NAME = 60;
    private static final int MOST_KNOWN = 10_000;

    private final AttemptLimiter addresses;
    private final AttemptLimiter names;
    private final AttemptLimiter namesEverywhere;
    private final AttemptLimiter registrations;
    /** Where each player has logged in from before, the oldest first. */
    private final Set<String> known = Collections.synchronizedSet(Collections.newSetFromMap(new LinkedHashMap<>() {
        private static final long serialVersionUID = 1L;
        @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) { return size() > MOST_KNOWN; }
    }));
    private final AttemptLimiter deletions;
    private final AttemptLimiter resets;
    private final AttemptLimiter confirmations;
    private final AttemptLimiter messages;
    private final AttemptLimiter guests;

    public AttemptFilter(Clock clock) {
        addresses = new AttemptLimiter(100, Duration.ofMinutes(15), clock);
        names = new AttemptLimiter(10, Duration.ofMinutes(15), clock);
        // Also stops somebody who has many addresses. It does not count for a player who has logged in from the same place before.
        namesEverywhere = new AttemptLimiter(300, Duration.ofHours(1), clock);
        registrations = new AttemptLimiter(20, Duration.ofHours(1), clock);
        deletions = new AttemptLimiter(10, Duration.ofMinutes(15), clock);
        resets = new AttemptLimiter(10, Duration.ofMinutes(15), clock);
        confirmations = new AttemptLimiter(10, Duration.ofMinutes(15), clock);
        messages = new AttemptLimiter(5, Duration.ofHours(1), clock);
        guests = new AttemptLimiter(20, Duration.ofHours(1), clock);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String from = place(request.getRemoteAddr());
        boolean allowed = switch (LIMITED.stream().filter(limited -> limited.getValue().matches(request)).map(Map.Entry::getKey).findFirst().orElse("")) {
            case LOGIN -> addresses.allow(from) && names.allow(nameAndPlace(request)) && (known.contains(nameAndPlace(request)) || namesEverywhere.allow(nameOf(request)));
            case REGISTER -> registrations.allow(from);
            // Somebody who finds an open browser must not be able to guess the password there.
            case DELETE -> deletions.allow(from);
            // The codes have 8 characters of 31 kinds and are valid for half an hour.
            case CONFIRM -> confirmations.allow(from);
            case FORGOT -> messages.allow(from);
            case RESET -> resets.allow(from);
            case GUEST -> guests.allow(from);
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
    public void loggedIn(HttpServletRequest request) {
        names.forget(nameAndPlace(request));
        known.add(nameAndPlace(request));
    }

    /** The place is part of the key, so that a stranger cannot lock a player out. */
    private static String nameAndPlace(HttpServletRequest request) { return place(request.getRemoteAddr()) + " " + nameOf(request); }

    private static String nameOf(HttpServletRequest request) {
        String name = request.getParameter("username");
        return name == null || name.length() > LONGEST_NAME ? "" : AccountService.key(name);
    }

    /** A home or a phone has a whole network of 2^64 addresses in version 6, so all of them count as one. */
    static String place(String address) {
        if (address == null || !address.contains(":")) return String.valueOf(address);
        try {
            // With a colon it is never looked up as a name.
            return InetAddress.getByName(address) instanceof Inet6Address six ? HexFormat.of().formatHex(six.getAddress(), 0, 8) : address;
        } catch (UnknownHostException other) {
            return address;
        }
    }
}
