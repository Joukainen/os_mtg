package org.osswe.mtg.network;

import jakarta.servlet.DispatcherType;
import org.osswe.mtg.account.AttemptFilter;
import org.osswe.mtg.account.Guest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthenticatedAuthorizationManager;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.CsrfConfigurer;
import org.springframework.security.config.annotation.web.configurers.RequestCacheConfigurer;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;

import java.time.Clock;
import java.util.Set;

/**
 * Lets anyone log in and create an account. Everything else, including the game page and the game connection,
 * requires a login. The channel at /tv only shows robots. A guest is let in without an account, but only to play against a robot.
 */
@Configuration
public class SecurityConfiguration {
    /**
     * The browser only runs scripts, uses styles and connects to addresses of this server, and never a script or a style that is written
     * into a page. So a name or a deck that somebody has filled with code does nothing. The small pictures in the styles are "data:".
     */
    static final String CONTENT_POLICY = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; "
            + "form-action 'self'; frame-ancestors 'none'; base-uri 'none'";
    /** The only page with cards on it. While players may choose the pictures of the printed cards, it may also get pictures from where they are. */
    private static final Set<String> PAGE_WITH_CARDS = Set.of("/", "/index.html");

    static String contentPolicy(String path, boolean originalArt) {
        return originalArt && PAGE_WITH_CARDS.contains(path) ? CONTENT_POLICY.replace("img-src 'self' data:", "img-src 'self' data: " + OriginalArt.SOURCE) : CONTENT_POLICY;
    }

    /**
     * Nobody on the way may change a page. Cloudflare put a script that counts visitors into the pages for everybody outside Europe. No browser
     * ran it, because of the policy above, but the pages were no longer the same as in the open code.
     */
    static final String UNCHANGED = "no-cache, no-store, max-age=0, must-revalidate, no-transform";

    @Bean
    PasswordEncoder passwordEncoder() { return PasswordEncoderFactories.createDelegatingPasswordEncoder(); }

    /** Knows who is logged in where, so that all of it can end when an account is deleted or gets a new password. */
    @Bean
    SessionRegistry sessionRegistry() { return new SessionRegistryImpl(); }

    /** Tells the registry when a login has ended. */
    @Bean
    HttpSessionEventPublisher sessionEvents() { return new HttpSessionEventPublisher(); }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SessionRegistry sessions, OriginalArt originalArt) throws Exception {
        AttemptFilter attempts = new AttemptFilter(Clock.systemUTC());
        MediaTypeRequestMatcher page = new MediaTypeRequestMatcher(MediaType.TEXT_HTML);
        page.setIgnoredMediaTypes(Set.of(MediaType.ALL));
        return http
                .authorizeHttpRequests(requests -> requests
                        // A missing file should answer 404 instead of redirecting to the login page.
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.FORWARD).permitAll()
                        .requestMatchers(HttpMethod.GET, "/css/**", "/js/**", "/avatars/**", "/actuator/health",
                                "/login", "/login.html", "/security", "/security.html", "/faq", "/faq.html", "/contest.html", "/tv", "/tv.html", "/api/tv", "/img/battlefields/**", "/img/cellar.webp", "/img/os-logo.png", "/img/os-badge.png", "/api/account", "/api/account/email", "/api/protocol", "/api/program").permitAll()
                        .requestMatchers(HttpMethod.POST, AttemptFilter.REGISTER, AttemptFilter.CONFIRM, AttemptFilter.FORGOT, AttemptFilter.RESET, AttemptFilter.GUEST).permitAll()
                        // What the page asks for when it opens. A guest has nothing of their own there, and all the rest needs an account.
                        .requestMatchers(HttpMethod.GET, "/api/decks", "/api/decks/shared", "/api/decks/limited", "/api/decks/sent", "/api/decks/rulesets", "/api/own-cards", "/api/playmats", "/api/rating-rules").authenticated()
                        .requestMatchers("/api/**").access(AuthorizationManagers.allOf(AuthenticatedAuthorizationManager.authenticated(), AuthorizationManagers.not(AuthorityAuthorizationManager.hasRole(Guest.ROLE))))
                        .anyRequest().authenticated())
                .headers(headers -> headers.addHeaderWriter((request, response) -> response.setHeader("Content-Security-Policy", contentPolicy(request.getServletPath(), originalArt.isOn())))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN))
                        .addHeaderWriter((request, response) -> {
                            if (response.getContentType() != null && response.getContentType().startsWith(MediaType.TEXT_HTML_VALUE)) response.setHeader("Cache-Control", UNCHANGED);
                        }))
                // The page sends the XSRF-TOKEN cookie back in the X-XSRF-TOKEN header.
                .csrf(CsrfConfigurer::spa)
                // The login page always goes to the start page. Keeping what was asked for would give every visitor a session, which takes memory for hours.
                .requestCache(RequestCacheConfigurer::disable)
                .formLogin(login -> login.loginPage("/login").loginProcessingUrl(AttemptFilter.LOGIN)
                        .successHandler((request, response, player) -> {
                            attempts.loggedIn(request);
                            response.setStatus(HttpStatus.NO_CONTENT.value());
                        })
                        .failureHandler((request, response, failure) -> response.setStatus(HttpStatus.UNAUTHORIZED.value())))
                // A login that has ended is treated like no login at all.
                .sessionManagement(login -> login.sessionConcurrency(many -> many.maximumSessions(-1).sessionRegistry(sessions)
                        .expiredSessionStrategy(ended -> ended.getFilterChain().doFilter(ended.getRequest(), ended.getResponse()))))
                .logout(logout -> logout.logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
                .exceptionHandling(errors -> errors
                        .defaultAuthenticationEntryPointFor(new LoginUrlAuthenticationEntryPoint("/login"), page)
                        .defaultAuthenticationEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED), request -> true))
                .addFilterBefore(attempts, UsernamePasswordAuthenticationFilter.class)
                .build();
    }
}
