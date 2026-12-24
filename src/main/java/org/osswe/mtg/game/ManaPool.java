package org.osswe.mtg.game;

import org.osswe.mtg.card.ManaCost;

import java.util.Optional;

/** An amount of mana by type: a player's unspent mana, mana being added, or a payment. */
public record ManaPool(int white, int blue, int black, int red, int green, int colorless) {
    public ManaPool {
        if (white < 0 || blue < 0 || black < 0 || red < 0 || green < 0 || colorless < 0) {
            throw new IllegalArgumentException("Mana pool values cannot be negative");
        }
    }

    public static ManaPool empty() { return new ManaPool(0, 0, 0, 0, 0, 0); }

    /** Parses one letter per mana, for example "CC" or "WU". */
    public static ManaPool of(String symbols) {
        int[] amounts = new int[6];
        for (char symbol : symbols.toCharArray()) {
            int index = "WUBRGC".indexOf(symbol);
            if (index < 0) throw new IllegalArgumentException("Unknown mana symbol: " + symbol);
            amounts[index]++;
        }
        return of(amounts);
    }

    private static ManaPool of(int[] a) { return new ManaPool(a[0], a[1], a[2], a[3], a[4], a[5]); }

    private int[] amounts() { return new int[]{white, blue, black, red, green, colorless}; }

    public int total() { return white + blue + black + red + green + colorless; }

    public boolean contains(ManaPool other) {
        return white >= other.white && blue >= other.blue && black >= other.black
                && red >= other.red && green >= other.green && colorless >= other.colorless;
    }

    public ManaPool plus(ManaPool other) {
        return new ManaPool(white + other.white, blue + other.blue, black + other.black,
                red + other.red, green + other.green, colorless + other.colorless);
    }

    public ManaPool minus(ManaPool other) {
        return new ManaPool(white - other.white, blue - other.blue, black - other.black,
                red - other.red, green - other.green, colorless - other.colorless);
    }

    /** Of each type, the smaller of the two amounts. */
    public ManaPool atMost(ManaPool other) {
        return new ManaPool(Math.min(white, other.white), Math.min(blue, other.blue), Math.min(black, other.black),
                Math.min(red, other.red), Math.min(green, other.green), Math.min(colorless, other.colorless));
    }

    private static ManaPool typedPart(ManaCost cost) {
        return new ManaPool(cost.white(), cost.blue(), cost.black(), cost.red(), cost.green(), cost.colorless());
    }

    /** True if this is exactly enough mana for the cost, with nothing left over. */
    public boolean paysExactly(ManaCost cost, int chosenX) {
        return contains(typedPart(cost)) && total() == cost.manaValueOnStack(chosenX);
    }

    /** One valid payment from this pool: generic costs use colorless mana first, then the most plentiful color. */
    public Optional<ManaPool> suggestPayment(ManaCost cost, int chosenX) {
        ManaPool payment = typedPart(cost);
        if (chosenX < 0 || chosenX > total() || !contains(payment) || total() < cost.manaValueOnStack(chosenX)) {
            return Optional.empty();
        }
        int[] left = minus(payment).amounts();
        int[] paid = payment.amounts();
        for (int needed = cost.manaValueOnStack(chosenX) - payment.total(); needed > 0; needed--) {
            int pick = 5;
            if (left[5] == 0) for (int i = 0; i < 5; i++) if (left[i] > left[pick]) pick = i;
            left[pick]--;
            paid[pick]++;
        }
        return Optional.of(of(paid));
    }
}
