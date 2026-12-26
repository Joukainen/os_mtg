package org.osswe.mtg;

import org.osswe.mtg.network.MatchLogReader;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.io.IOException;
import java.util.List;

@SpringBootApplication
public class OsSweMtgApplication {
    /** With {@code match-log} as the first argument, it only reads the records of the games, and no server is started. */
    public static void main(String[] args) throws IOException {
        if (args.length > 0 && args[0].equals("match-log")) System.exit(MatchLogReader.run(List.of(args).subList(1, args.length), System.getenv(), System.out));
        SpringApplication.run(OsSweMtgApplication.class, args);
    }
}
