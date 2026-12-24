package org.osswe.mtg.network;

import org.osswe.mtg.card.Ruleset;

/**
 * What two players agree on before they play.
 *
 * @param bestOf 1 or 3 games
 */
record Terms(int bestOf, Ruleset ruleset) {}
