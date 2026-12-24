package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.network.Rating.Kind;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Uses the real database in memory. */
@SpringBootTest
class StoredRatingsTest {
    @Autowired private Ratings ratings;
    @Autowired private AccountService accounts;

    @Test
    void ratingsAreKeptAndGoneWithTheAccount() {
        assertEquals(Rating.NEW, ratings.of("Nobody", Kind.RANKED));
        ratings.save(Kind.RANKED, "Åke", new Rating(1520, 1, 0, 0), "Ylva", new Rating(1480, 0, 1, 0));
        ratings.save(Kind.RANKED, "Åke", new Rating(1760, 9, 2, 1), "Ylva", new Rating(1790, 8, 2, 2));
        ratings.save(Kind.CASUAL, "Åke", new Rating(1900, 20, 0, 0), "Ylva", new Rating(1300, 0, 20, 0));
        assertEquals(new Rating(1760, 9, 2, 1), ratings.of("åke", Kind.RANKED));
        assertEquals(new Rating(1300, 0, 20, 0), ratings.of("Ylva", Kind.CASUAL));
        assertEquals(List.of("ylva", "åke"), ratings.best());
        accounts.delete("Ylva");
        accounts.delete("Åke");
        assertEquals(Rating.NEW, ratings.of("Ylva", Kind.CASUAL));
        assertEquals(List.of(), ratings.best());
    }
}
