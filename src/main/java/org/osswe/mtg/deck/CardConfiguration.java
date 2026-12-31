package org.osswe.mtg.deck;

import org.osswe.mtg.card.CardCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/** Which cards this server has, and for whom. Premodern is closed until a setting opens it, and then its cards are unknown to everybody. */
@Configuration
class CardConfiguration {
    private static final Logger LOG = LoggerFactory.getLogger(CardConfiguration.class);

    @Bean
    CardAccess access(@Value("${os-swe.premodern}") boolean premodern, @Value("${os-swe.premodern-players}") List<String> players) {
        CardAccess access = new CardAccess(premodern, players);
        // The names are nobody else's business, so only the number is written.
        if (access.chosen() > 0) LOG.info("Premodern is open for {} accounts only", access.chosen());
        return access;
    }

    @Bean
    CardCatalog cards(CardAccess access) { return access.all(); }
}
