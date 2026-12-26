package org.osswe.mtg.network;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Shuffles that both players can check when the match is over. docs/PROTOCOL.md says exactly how, so that any client can do it.
 *
 * <p>The server chooses a secret before the match and shows its hash. Before each game, both players add a number. They show the hash
 * of it first, so that nobody, not even the server, can choose a number after having seen the other one. Every order of a library
 * follows from the secret, the two numbers and the cards. So do the dice that decide who chooses who begins.
 */
final class FairShuffle {
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

    /** Before a library was shuffled: whose it was, and what was in it. @param player 0 for the first seat, and 1 for the other */
    record Pile(int player, Map<String, Integer> cards) {}

    /**
     * One game. The lists have one place for each seat.
     *
     * @param locks   the hash of each number; null for a player who did not add one
     * @param numbers null for a player who did not add one
     * @param dice    every throw in order, each with the two dice of the first seat and then of the other; empty for a game without dice
     */
    record Game(UUID gameId, List<String> locks, List<String> numbers, List<Pile> piles, List<List<Integer>> dice) {}

    /** What is saved, and also what the players receive when the match is over. Before that, it must never be sent to a player. */
    record Saved(String secret, List<String> players, List<Game> games) {}

    private final String secret;
    private final List<String> players;
    private final List<Game> games = new ArrayList<>();

    FairShuffle(SecureRandom random, List<String> players) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        secret = HexFormat.of().formatHex(bytes);
        this.players = List.copyOf(players);
    }

    FairShuffle(Saved saved) {
        secret = saved.secret();
        players = saved.players();
        saved.games().forEach(game -> games.add(new Game(game.gameId(), noted(game.locks()), noted(game.numbers()), new ArrayList<>(game.piles()), new ArrayList<>(game.dice()))));
    }

    /** A copy with room for null. */
    private static List<String> noted(List<String> values) { return new ArrayList<>(values); }

    synchronized Saved saved() {
        return new Saved(secret, players, games.stream().map(game -> new Game(game.gameId(), noted(game.locks()), noted(game.numbers()), List.copyOf(game.piles()), List.copyOf(game.dice()))).toList());
    }

    /** What the players see before the match. It says nothing about the secret. */
    String lock() { return sha256("ost-secret:" + secret); }

    synchronized void begin(UUID gameId) {
        games.add(new Game(gameId, noted(Arrays.asList(null, null)), noted(Arrays.asList(null, null)), new ArrayList<>(), new ArrayList<>()));
    }

    private Game now() { return games.getLast(); }

    synchronized List<String> locks() { return noted(now().locks()); }

    synchronized boolean hasLock(String player) { return now().locks().get(players.indexOf(player)) != null; }

    synchronized boolean hasNumber(String player) { return now().numbers().get(players.indexOf(player)) != null; }

    synchronized void lockNumber(String player, String lock) {
        if (lock == null || !HASH.matcher(lock).matches()) throw new IllegalArgumentException("A lock is a SHA-256 hash");
        now().locks().set(players.indexOf(player), lock);
    }

    synchronized void showNumber(String player, String number) {
        if (number == null || !HASH.matcher(number).matches()) throw new IllegalArgumentException("A number has 64 hexadecimal digits");
        if (!numberLock(now().gameId(), player, number).equals(now().locks().get(players.indexOf(player)))) {
            throw new IllegalArgumentException("The number does not fit the lock");
        }
        now().numbers().set(players.indexOf(player), number);
    }

    static String numberLock(UUID gameId, String player, String number) { return sha256("ost-number:" + gameId + ":" + player + ":" + number); }

    /** Two dice for each player, until one of them has more. @return 0 if the first seat won, and 1 for the other */
    synchronized int throwDice() {
        Chance chance = new Chance(seed(now()) + ":dice");
        for (;;) {
            List<Integer> thrown = new ArrayList<>();
            for (int die = 0; die < 4; die++) thrown.add(chance.below(6) + 1);
            now().dice().add(List.copyOf(thrown));
            int difference = thrown.get(0) + thrown.get(1) - thrown.get(2) - thrown.get(3);
            if (difference != 0) return difference > 0 ? 0 : 1;
        }
    }

    synchronized List<List<Integer>> dice() { return List.copyOf(now().dice()); }

    /** Remembers what was shuffled. The order follows from it. */
    synchronized void shuffled(int player, Map<String, Integer> cards) { now().piles().add(new Pile(player, new TreeMap<>(cards))); }

    synchronized int piles(int player) { return (int) now().piles().stream().filter(pile -> pile.player() == player).count(); }

    /** @param number how many times this library has been shuffled before in this game */
    synchronized <T> List<T> order(int player, int number, Map<T, String> names, Comparator<T> amongEqual) {
        List<T> cards = new ArrayList<>(names.keySet());
        cards.sort(Comparator.comparing((T card) -> names.get(card)).thenComparing(amongEqual));
        Chance chance = new Chance(seed(now()) + ":" + player + ":" + number);
        for (int last = cards.size() - 1; last > 0; last--) Collections.swap(cards, last, chance.below(last + 1));
        return cards;
    }

    private String seed(Game game) {
        return sha256("ost-seed:" + game.gameId() + ":" + secret + ":" + game.numbers().stream().map(number -> number == null ? "-" : number).reduce((one, two) -> one + ":" + two).orElseThrow());
    }

    /** Numbers of 32 bits from one hash after the other. */
    private static final class Chance {
        private final String seed;
        private int block;
        private byte[] bytes = new byte[0];
        private int place;

        Chance(String seed) { this.seed = seed; }

        private long next() {
            if (place == bytes.length) {
                bytes = digest(seed + ":" + block++);
                place = 0;
            }
            long value = 0;
            for (int i = 0; i < 4; i++) value = value << 8 | bytes[place++] & 0xff;
            return value;
        }

        /** Every number from 0 is equally likely. The highest values are not used, since they would make the first ones more likely. */
        int below(int bound) {
            long limit = (1L << 32) / bound * bound, value;
            do value = next(); while (value >= limit);
            return (int) (value % bound);
        }
    }

    static String sha256(String text) { return HexFormat.of().formatHex(digest(text)); }

    private static byte[] digest(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static Map<String, Integer> counted(Iterable<String> names) {
        Map<String, Integer> cards = new LinkedHashMap<>();
        for (String name : names) cards.merge(name, 1, Integer::sum);
        return cards;
    }
}
