package org.osswe.mtg.network;

import java.util.HashMap;
import java.util.Map;

final class MemoryProfiles implements Profiles {
    private final Map<String, Profile> profiles = new HashMap<>();

    @Override public Profile of(String player) { return profiles.getOrDefault(player, new Profile(null, false)); }

    @Override public void save(String player, Profile profile) { profiles.put(player, profile); }
}
