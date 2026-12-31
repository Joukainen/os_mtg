package org.osswe.mtg.deck;

import org.osswe.mtg.account.AccountService;
import org.osswe.mtg.card.CardCatalog;

import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Which cards each player can use on this server. Premodern can be closed, open for everybody, or open for some accounts only. For everybody
 * else the server is then the same as when it is closed: the cards are unknown, and the rules are not there.
 */
public final class CardAccess {
    private final CardCatalog all, closed;
    /** The keys of the only accounts that can play Premodern. Empty if there is no difference between the players. */
    private final Set<String> chosen;

    /**
     * @param premodern whether Premodern is open for everybody. It does not count when there are names in {@code players}
     * @param players   the only accounts that it is open for, without regard to upper and lower case
     */
    public CardAccess(boolean premodern, Collection<String> players) {
        chosen = players.stream().filter(name -> !name.isBlank()).map(AccountService::key).collect(Collectors.toUnmodifiableSet());
        all = CardCatalog.load(premodern || !chosen.isEmpty());
        closed = chosen.isEmpty() ? all : CardCatalog.load();
    }

    private CardAccess(CardCatalog catalog) {
        all = closed = catalog;
        chosen = Set.of();
    }

    /** The same cards for everybody. */
    public static CardAccess forAll(CardCatalog catalog) { return new CardAccess(catalog); }

    /** Every card that somebody can use here. The games are played with these. */
    public CardCatalog all() { return all; }

    /** The cards that this player can use. */
    public CardCatalog of(String player) { return chosen.contains(AccountService.key(player)) ? all : closed; }

    /** How many accounts Premodern is open for, or 0 if there is no difference between the players. */
    int chosen() { return chosen.size(); }
}
