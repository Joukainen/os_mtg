package org.osswe.mtg.network;

import java.util.Map;
import java.util.UUID;

/** Keeps the games that are being played, so that they survive a restart of the server. */
interface GameStore {
    /** Replaces what was kept of this game earlier. */
    void save(UUID gameId, byte[] game);

    void delete(UUID gameId);

    /** All games that can be read. */
    Map<UUID, byte[]> load();
}
