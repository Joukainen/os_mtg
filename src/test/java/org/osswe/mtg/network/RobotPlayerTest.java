package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.card.CardCatalog;
import org.osswe.mtg.card.Ruleset;
import org.osswe.mtg.deck.DeckLibrary.SharedDeck;
import org.osswe.mtg.game.GameStep;
import org.osswe.mtg.network.GameView.CardView;
import org.osswe.mtg.network.GameView.DecisionView;
import org.osswe.mtg.network.GameView.PlayerInfo;

import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What every robot does, whichever deck it plays, in whole games against another robot. */
class RobotPlayerTest {
    private static final CardCatalog CATALOG = CardCatalog.load();
    private static final String VAULT = "Mana Vault", ONE = Robots.NAME + "One", TWO = Robots.NAME + "Two";
    private static final int GAMES = 24;
    private static final Map<String, Integer> DECK = Map.of("Mountain", 28, "Mishra's Factory", 4, VAULT, 1, "Su-Chi", 4, "Juggernaut", 4, "Hill Giant", 4,
            "Hurloon Minotaur", 4, "Triskelion", 4, "Shivan Dragon", 4, "Dragon Whelp", 3);

    /** @return how often Mana Vault hurt a robot with little life and enough lands to untap it, and how often it was untapped */
    private static int[] play(DeckAdvice advice) {
        AtomicInteger needless = new AtomicInteger(), untapped = new AtomicInteger();
        SharedDeck deck = new SharedDeck(UUID.randomUUID(), "Vault", "", DECK, Map.of(), List.of(Ruleset.SWEDISH));
        IntStream.range(0, GAMES).parallel().forEach(seed -> {
            boolean[] wasTapped = new boolean[1];
            RobotGame game = new RobotGame(new RobotGame.Pilot(ONE, deck, advice), new RobotGame.Pilot(TWO, deck, DeckAdvice.NONE), CATALOG, InstantSource.system(), new Random(seed),
                    (robot, update) -> {
                        GameView view = update.view();
                        if (!robot.equals(ONE) || !view.activePlayer().equals(view.you())) return;
                        PlayerInfo me = view.players().getFirst();
                        Optional<CardView> vault = me.battlefield().stream().filter(card -> card.name().equals(VAULT)).findFirst();
                        long lands = me.battlefield().stream().filter(card -> card.name().equals("Mountain") && !card.tapped()).count();
                        if (view.step() == GameStep.DRAW && !view.stack().isEmpty() && vault.filter(CardView::tapped).isPresent() && me.life() <= 10 && lands >= 4) needless.incrementAndGet();
                        if (wasTapped[0] && vault.filter(card -> !card.tapped()).isPresent()) untapped.incrementAndGet();
                        wasTapped[0] = vault.filter(CardView::tapped).isPresent();
                    });
            game.begin();
            while (!game.isOver()) game.decide();
            assertFalse(game.hasFailed());
        });
        return new int[]{needless.get(), untapped.get()};
    }

    @Test
    void itUntapsManaVaultBeforeTheDamageIsTooMuch() {
        int[] usual = play(DeckAdvice.NONE);
        assertEquals(0, usual[0]);
        assertTrue(usual[1] > 0);
        int[] neverPays = play(new DeckAdvice() {
            @Override
            public Optional<List<UUID>> pick(RobotPlayer robot, DecisionView asked) { return asked.kind().equals("PAY_COST") ? Optional.of(List.of()) : Optional.empty(); }
        });
        assertTrue(neverPays[0] > 0, "Without paying, it hurts itself when it does not have to");
        assertEquals(0, neverPays[1]);
    }
}
