package org.osswe.mtg.engine;

public class GameRuleViolation extends RuntimeException {
    private static final long serialVersionUID = 1L;
    /** Without a stack trace, because {@link LegalChoices} finds the legal actions by trying many illegal ones. */
    public GameRuleViolation(String message) { super(message, null, false, false); }
}
