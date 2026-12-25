package org.osswe.mtg.network;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/** Tells the players how ratings are calculated, with the numbers that are really used. */
@RestController
class RatingController {
    /**
     * @param start     the rating of a new player
     * @param placement how many matches move the rating faster and give no rank
     * @param fast      the most a rating can move in one of those matches
     * @param normal    the most it can move afterwards
     * @param moxen     how many players can have The Nine Moxen
     */
    record Rules(int start, int placement, int fast, int normal, int moxen, List<Step> ranks, List<Example> examples) {}

    /** @param from the lowest rating that gives the rank */
    record Step(Rating.Rank rank, int from) {}

    /** What a match is worth after the placement matches.
     *  @param opponent how much higher the rating of the opponent is
     *  @param chance   to win, in percent */
    record Example(int opponent, int chance, int win, int loss) {}

    @GetMapping("/api/rating-rules")
    Rules rules() {
        return new Rules(Rating.START, Rating.PLACEMENT, Rating.FAST, Rating.NORMAL, Rating.MOXEN,
                Arrays.stream(Rating.Rank.values()).map(rank -> new Step(rank, rank.from)).toList(),
                IntStream.of(200, 100, 0, -100, -200).mapToObj(RatingController::example).toList());
    }

    private static Example example(int better) {
        Rating you = new Rating(Rating.START, Rating.PLACEMENT, 0, 0), opponent = new Rating(Rating.START + better, Rating.PLACEMENT, 0, 0);
        return new Example(better, (int) Math.round(100 * you.chance(opponent)), you.change(1, opponent), you.change(0, opponent));
    }
}
