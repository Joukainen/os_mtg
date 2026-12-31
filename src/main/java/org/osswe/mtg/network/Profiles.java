package org.osswe.mtg.network;

import java.text.Normalizer;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Keeps what the players have chosen to show about themselves. */
interface Profiles {
    /** Our own fighters. Each has a picture with this name in static/avatars. */
    Set<String> AVATARS = Set.of("dawnfist", "undertow", "gravehook", "cinderheel", "bramblehorn", "brassjaw", "thunderpalm", "duskveil");
    /** The picture of the robot that keeps the Grid. No player can choose it. */
    String GRID_KEEPER = "thegridprotector";
    /** The picture of Robot Spellslingerx13. The owner of the robot can use it too, and nobody else. */
    String SPELLSLINGER = "spellslinger";
    Set<String> OF_ROBOTS = Set.of(GRID_KEEPER, SPELLSLINGER);
    /** The backs anybody can choose for their cards. Each has a picture with this name in static/img/sleeves. */
    List<String> SLEEVES = List.of("fire", "lmc");
    /** Each of these belongs to one player, the first who writes its code. The codes are among the settings of the server,
     *  and {@link LockedSleeveController} has the pictures. */
    List<String> LOCKED_SLEEVES = List.of("tryllepapp");

    /**
     * @param affiliation a clan or team, shown as [clan] before the name; null if there is none
     * @param avatar      the picture the player has chosen, one of {@link #AVATARS} or {@link #OF_ROBOTS}; null if there is none
     * @param sleeve      the back of the player's cards, one of {@link #SLEEVES} or {@link #LOCKED_SLEEVES}; null if the player has not chosen
     * @param hidden      whether the player is left out of the list of those who are online
     */
    record Profile(String affiliation, String avatar, String sleeve, boolean hidden) {
        /** The same letters as in names. Brackets are not allowed, so that nobody can imitate another name. */
        private static final Pattern AFFILIATION = Pattern.compile("[\\p{IsLatin}0-9_.'-]+( [\\p{IsLatin}0-9_.'-]+)*");
        private static final int LONGEST = 16;
        static final Profile NONE = new Profile(null, null, false);

        Profile(String affiliation, String avatar, boolean hidden) { this(affiliation, avatar, null, hidden); }

        public Profile {
            if (affiliation != null) affiliation = Normalizer.normalize(affiliation.strip(), Normalizer.Form.NFC);
            if (affiliation != null && affiliation.isEmpty()) affiliation = null;
            if (affiliation != null && (affiliation.length() > LONGEST || !AFFILIATION.matcher(affiliation).matches())) {
                throw new IllegalArgumentException("Use up to " + LONGEST + " letters, digits, spaces and - _ . ' in the clan name");
            }
            if (avatar != null && !AVATARS.contains(avatar) && !OF_ROBOTS.contains(avatar)) throw new IllegalArgumentException("There is no such avatar");
            if (sleeve != null && !SLEEVES.contains(sleeve) && !LOCKED_SLEEVES.contains(sleeve)) throw new IllegalArgumentException("There are no such sleeves");
        }
    }

    Profile of(String player);

    void save(String player, Profile profile);

    /** The locked sleeves that belong to the player. */
    List<String> unlocked(String player);

    /** Gives a locked sleeve to the player for good. Returns false if somebody else has it. */
    boolean unlock(String player, String sleeve);
}
