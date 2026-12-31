package org.osswe.mtg.account;

/** Somebody who tries the game against a robot without an account. Guests have no password, and nothing about them is stored after the game. */
public final class Guest {
    /** The names have a space, which no account can have, so a guest can never be mistaken for a player or the other way round. */
    public static final String NAME = "Guest ";
    /** The role in the login. A player has another one. */
    public static final String ROLE = "GUEST";

    private Guest() {}

    public static boolean isGuest(String name) { return name != null && name.startsWith(NAME); }
}
