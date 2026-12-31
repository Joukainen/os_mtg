package org.osswe.mtg.network;

import java.util.HashMap;
import java.util.Map;

final class MemoryProfiles implements Profiles {
    private final Map<String, Profile> profiles = new HashMap<>();

    @Override public Profile of(String player) { return profiles.getOrDefault(player, Profile.NONE); }

    @Override public void save(String player, Profile profile) { profiles.put(player, profile); }

    private final Map<String, String> owners = new HashMap<>();

    @Override public java.util.List<String> unlocked(String player) { return LOCKED_SLEEVES.stream().filter(sleeve -> player.equals(owners.get(sleeve))).toList(); }

    @Override public boolean unlock(String player, String sleeve) { return player.equals(owners.computeIfAbsent(sleeve, any -> player)); }
}
