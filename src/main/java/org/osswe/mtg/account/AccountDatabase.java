package org.osswe.mtg.account;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Keeps the accounts in one SQLite file, which survives a sudden stop of the server. */
@Configuration
public class AccountDatabase {
    static final String MEMORY = ":memory:";

    @Bean
    HikariDataSource accountDataSource(@Value("${os-swe.accounts-file}") String file) throws IOException {
        // SQLite creates the file, but not its directory.
        if (!file.equals(MEMORY)) Files.createDirectories(Path.of(file).toAbsolutePath().getParent());
        HikariDataSource database = new HikariDataSource();
        database.setJdbcUrl("jdbc:sqlite:" + file);
        // One connection is enough, and SQLite allows only one writer. It is never replaced, since that would empty :memory:.
        database.setMaximumPoolSize(1);
        database.setMaxLifetime(0);
        return database;
    }
}
