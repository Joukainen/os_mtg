package org.osswe.mtg.account;

import java.io.IOException;

/** Sends messages to players. */
public interface Mail {
    void send(String to, String subject, String text) throws IOException;
}
