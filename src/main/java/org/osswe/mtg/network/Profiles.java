package org.osswe.mtg.network;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Keeps what the players have chosen to show about themselves. */
interface Profiles {
    /**
     * @param affiliation a clan or team, shown as [clan] before the name; null if there is none
     * @param hidden      whether the player is left out of the list of those who are online
     */
    record Profile(String affiliation, boolean hidden) {
        /** The same letters as in names. Brackets are not allowed, so that nobody can imitate another name. */
        private static final Pattern AFFILIATION = Pattern.compile("[\\p{IsLatin}0-9_.'-]+( [\\p{IsLatin}0-9_.'-]+)*");
        private static final int LONGEST = 16;

        public Profile {
            if (affiliation != null) affiliation = Normalizer.normalize(affiliation.strip(), Normalizer.Form.NFC);
            if (affiliation != null && affiliation.isEmpty()) affiliation = null;
            if (affiliation != null && (affiliation.length() > LONGEST || !AFFILIATION.matcher(affiliation).matches())) {
                throw new IllegalArgumentException("Use up to " + LONGEST + " letters, digits, spaces and - _ . ' in the clan name");
            }
        }
    }

    Profile of(String player);

    void save(String player, Profile profile);
}
