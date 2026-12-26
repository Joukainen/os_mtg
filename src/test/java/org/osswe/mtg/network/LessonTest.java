package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.osswe.mtg.engine.LegalChoices.ActionKind;
import org.osswe.mtg.network.Lesson.Act;
import org.osswe.mtg.network.Lesson.Compare;
import org.osswe.mtg.network.Lesson.Condition;
import org.osswe.mtg.network.Lesson.Deed;
import org.osswe.mtg.network.Lesson.Verdict;
import org.osswe.mtg.network.Lesson.What;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LessonTest {
    private static final Deed ORB = new Deed(Act.CAST, "Winter Orb");

    @Test
    void aConditionMustBeComplete() {
        assertThrows(IllegalArgumentException.class, () -> new Condition(null));
        assertThrows(IllegalArgumentException.class, () -> new Condition(What.LANDS));
        assertThrows(IllegalArgumentException.class, () -> new Condition(What.OUT));
        assertThrows(IllegalArgumentException.class, () -> new Condition(What.OWN_TURN, "Winter Orb"));
        assertThrows(IllegalArgumentException.class, () -> new Condition(What.LANDS, null, Compare.AT_MOST, 1_000));
        assertThrows(IllegalArgumentException.class, () -> new Condition(What.OUT, "x".repeat(61)));
        for (What what : What.values()) assertDoesNotThrow(() -> what.hasNumber() ? new Condition(what, null, Compare.AT_MOST, 3) : new Condition(what, what.hasText() ? "Winter Orb" : null));
    }

    @Test
    void aLessonHasAFewConditions() {
        UUID id = UUID.randomUUID();
        assertEquals(List.of(), new Lesson(id, true, Verdict.DO, ORB, null).when());
        assertThrows(IllegalArgumentException.class, () -> new Lesson(id, true, Verdict.DO, null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Lesson(id, true, Verdict.DO, ORB, java.util.Collections.nCopies(Lesson.MOST_CONDITIONS + 1, new Condition(What.OWN_TURN))));
        assertFalse(new Lesson(id, true, Verdict.DO, ORB, List.of()).turned(false).on());
    }

    @Test
    void manaIsNothingToTeach() { assertNull(Deed.actOf(ActionKind.ADD_MANA)); }
}
