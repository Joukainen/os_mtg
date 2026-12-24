package org.osswe.mtg.network;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.Optional;

/**
 * Which versions of docs/PROTOCOL.md this server speaks. The browser gets its client from the server, but an installed client can be older or
 * newer than the server, and must be told so instead of failing in the middle of a game.
 */
@RestController
class ClientProtocol {
    /** Goes up when a client that follows the version before would no longer work. New fields and new types of messages do not count. */
    static final int VERSION = 1;

    /** The oldest version that still works. */
    static final int OLDEST = 1;

    static final int TOO_OLD = 4001;
    static final int TOO_NEW = 4002;

    record Versions(int version, int oldest) {}

    @GetMapping("/api/protocol")
    Versions versions() { return new Versions(VERSION, OLDEST); }

    /** Why a client that connects to this address cannot be used, or nothing if it can. */
    static Optional<CloseStatus> refusal(URI address) { return refusal(address, OLDEST, VERSION); }

    static Optional<CloseStatus> refusal(URI address, int oldest, int newest) {
        String said = address == null ? null : UriComponentsBuilder.fromUri(address).build().getQueryParams().getFirst("protocol");
        int version;
        try {
            // Clients from before there were versions say nothing.
            version = said == null ? 1 : Integer.parseInt(said);
        } catch (NumberFormatException notANumber) {
            return Optional.of(CloseStatus.BAD_DATA.withReason("The protocol version must be a number"));
        }
        if (version < oldest) return Optional.of(new CloseStatus(TOO_OLD, "This client is too old. Get the newest version"));
        if (version > newest) return Optional.of(new CloseStatus(TOO_NEW, "This client is newer than the server"));
        return Optional.empty();
    }
}
