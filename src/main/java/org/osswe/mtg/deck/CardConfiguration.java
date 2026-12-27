package org.osswe.mtg.deck;

import org.osswe.mtg.card.CardCatalog;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Which cards this server has. Premodern is closed until the setting opens it, and then its cards are unknown to everybody. */
@Configuration
class CardConfiguration {
    @Bean
    CardCatalog cards(@Value("${os-swe.premodern}") boolean premodern) { return CardCatalog.load(premodern); }
}
