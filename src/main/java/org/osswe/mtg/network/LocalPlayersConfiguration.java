package org.osswe.mtg.network;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Logins for trying a two-player game on one computer. Set {@code OS_SWE_LOCAL_PLAYERS=anna,bo} to get one
 * login per name, with a new password in the log at every start. Without it, Spring's single development
 * login is used. This is not production authentication.
 */
@Configuration
@ConditionalOnProperty("os-swe.local-players")
public class LocalPlayersConfiguration {
    private static final Logger LOG = LoggerFactory.getLogger(LocalPlayersConfiguration.class);

    @Bean
    InMemoryUserDetailsManager localPlayers(@Value("${os-swe.local-players}") String names) {
        String password = UUID.randomUUID().toString();
        List<UserDetails> players = Arrays.stream(names.split(",")).map(String::trim).filter(name -> !name.isEmpty())
                .map(name -> User.withUsername(name).password("{noop}" + password).build()).toList();
        LOG.warn("Local test players {} can log in with password: {}", names, password);
        return new InMemoryUserDetailsManager(players);
    }
}
