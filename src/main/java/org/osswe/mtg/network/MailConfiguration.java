package org.osswe.mtg.network;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.account.AgentMail;
import org.osswe.mtg.account.EmailAccounts;
import org.osswe.mtg.account.Mail;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

/** Whether players need an email address for their account, and how the codes are sent. */
@Configuration
class MailConfiguration {
    @Bean
    EmailAccounts emailAccounts(JdbcClient database, PlatformTransactionManager transactions, AccountService accounts, @Value("${os-swe.mail.url}") String url, @Value("${os-swe.mail.inbox}") String inbox,
                                @Value("${os-swe.mail.key}") String key, @Value("${os-swe.mail.required}") boolean required, @Value("${os-swe.games.key:}") String givenKey,
                                @Value("${os-swe.games.key-file}") String keyFile, @Value("${os-swe.developers}") List<String> developers) throws IOException {
        Mail mail = key.isBlank() || inbox.isBlank() ? null : new AgentMail(url, inbox, key, Duration.ofMinutes(15));
        return new EmailAccounts(database, new TransactionTemplate(transactions), accounts, mail, required, givenKey.isBlank() ? EncryptedGameStore.keyFrom(Path.of(keyFile)) : EncryptedGameStore.decode(givenKey),
                Clock.systemUTC(), task -> Thread.ofVirtual().start(task), developers);
    }
}
