package com.incidentops.knowledge;

import org.junit.jupiter.api.Test;
import java.util.List;
import static com.incidentops.knowledge.HybridRanker.*;
import static org.junit.jupiter.api.Assertions.*;

class HybridRankerTest {
    private final List<Scored> keyword = List.of(new Scored("a", 4.0), new Scored("b", 2.0));
    private final List<Scored> vector = List.of(new Scored("b", 0.9), new Scored("c", 0.5));
    @Test void hybridCombinesNormalisedScoresWithDocumentedWeights() {
        List<Ranked> r = rank(Mode.HYBRID, keyword, vector, 10);
        Ranked b = r.stream().filter(x -> x.id().equals("b")).findFirst().orElseThrow();
        assertEquals(0.4 * 0.5 + 0.6 * 0.9, b.hybrid(), 1e-9);
        assertEquals("b", r.get(0).id());
    }
    @Test void keywordModeIgnoresVectorScores() {
        List<Ranked> r = rank(Mode.KEYWORD, keyword, vector, 10);
        assertEquals(List.of("a", "b"), r.stream().map(Ranked::id).toList());
    }
    @Test void vectorModeIgnoresKeywordScores() {
        List<Ranked> r = rank(Mode.VECTOR, keyword, vector, 10);
        assertEquals(List.of("b", "c"), r.stream().map(Ranked::id).toList());
    }
    @Test void ordersTiesByIdAndHonoursLimit() {
        List<Ranked> r = rank(Mode.VECTOR, List.of(), List.of(new Scored("z", 0.5), new Scored("m", 0.5), new Scored("a", 0.5)), 2);
        assertEquals(List.of("a", "m"), r.stream().map(Ranked::id).toList());
    }
    @Test void negativeVectorSimilarityCountsAsZero() { assertTrue(rank(Mode.VECTOR, List.of(), List.of(new Scored("x", -0.3)), 5).isEmpty()); }
    @Test void theKeywordWeightIsConfigurableAndTheVectorPartGetsTheRest() {
        Ranked b = rank(Mode.HYBRID, keyword, vector, 10, 0.25).stream().filter(x -> x.id().equals("b")).findFirst().orElseThrow();
        assertEquals(0.25 * 0.5 + 0.75 * 0.9, b.hybrid(), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> rank(Mode.HYBRID, keyword, vector, 10, 1.5));
        assertThrows(IllegalArgumentException.class, () -> rank(Mode.HYBRID, keyword, vector, 10, Double.NaN));
    }
    @Test void emptyInputsGiveEmptyResultAndLimitMustBePositive() {
        assertTrue(rank(Mode.HYBRID, List.of(), List.of(), 5).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> rank(Mode.HYBRID, List.of(), List.of(), 0));
    }
}
