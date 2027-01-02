package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.network.MessageLimiter.Answer;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class MessageLimiterTest {
    private Instant now = Instant.EPOCH;
    private final MessageLimiter limiter = new MessageLimiter(() -> now);

    @Test
    void somebodyWhoPlaysFastIsNeverStopped() {
        for (int message = 0; message < 1_000; message++) {
            assertEquals(Answer.ACCEPT, limiter.next("anna"));
            now = now.plusMillis(60);
        }
    }

    @Test
    void picturesHaveALimitOfTheirOwn() {
        MessageLimiter pictures = new MessageLimiter(() -> now, 2, 1);
        assertEquals(java.util.List.of(Answer.ACCEPT, Answer.ACCEPT, Answer.REFUSE), java.util.stream.Stream.generate(() -> pictures.next("anna")).limit(3).toList());
        now = now.plusSeconds(2);
        assertEquals(Answer.ACCEPT, pictures.next("anna"));
    }

    @Test
    void aFloodIsRefusedAndThenDisconnectedWithoutHarmingOthers() {
        for (int message = 0; message < MessageLimiter.AT_ONCE; message++) assertEquals(Answer.ACCEPT, limiter.next("anna"));
        for (int message = 1; message < MessageLimiter.REFUSED; message++) assertEquals(Answer.REFUSE, limiter.next("anna"));
        assertEquals(Answer.DISCONNECT, limiter.next("anna"));
        assertEquals(Answer.DISCONNECT, limiter.next("anna"));
        assertEquals(Answer.ACCEPT, limiter.next("bo"));
        limiter.removeOld();
        assertEquals(Answer.DISCONNECT, limiter.next("anna"), "Nobody is forgotten in the middle of a flood");
        now = now.plusSeconds(MessageLimiter.REFUSED / MessageLimiter.EACH_SECOND + 1);
        assertEquals(Answer.ACCEPT, limiter.next("anna"));
    }
}
