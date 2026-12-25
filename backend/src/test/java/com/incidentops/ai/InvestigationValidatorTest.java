package com.incidentops.ai;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class InvestigationValidatorTest {
    private static Map<String, Object> valid() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("summary", "s"); m.put("confidence", "HIGH"); m.put("confidenceExplanation", "why");
        m.put("probableCauses", List.of(Map.of("cause", "pool", "evidence", List.of("c1"))));
        m.put("evidence", List.of("c1")); m.put("recommendedActions", List.of("do x")); m.put("similarIncidents", List.of("INC-2"));
        m.put("runbooks", List.of("c1")); m.put("limitations", List.of()); m.put("missingEvidence", List.of("metrics"));
        return m;
    }
    private static List<String> check(Map<String, Object> m) { return InvestigationValidator.validate(m, Set.of("c1", "c2"), Set.of("INC-2")); }
    @Test void acceptsAWellFormedReply() { assertEquals(List.of(), check(valid())); }
    @Test void rejectsNonObject() { assertFalse(InvestigationValidator.validate(null, Set.of(), Set.of()).isEmpty()); }
    @Test void rejectsMissingAndUnexpectedKeys() {
        Map<String, Object> m = valid(); m.remove("summary"); m.put("tool_call", "delete");
        List<String> p = check(m);
        assertTrue(p.contains("missing key: summary"));
        assertTrue(p.contains("unexpected key: tool_call"));
    }
    @Test void rejectsACitationThatWasNotRetrieved() {
        Map<String, Object> m = valid(); m.put("evidence", List.of("forged"));
        assertTrue(check(m).stream().anyMatch(x -> x.contains("not retrieved for this request: forged")));
    }
    @Test void rejectsACitedCauseSourceThatWasNotRetrieved() {
        Map<String, Object> m = valid(); m.put("probableCauses", List.of(Map.of("cause", "x", "evidence", List.of("zzz"))));
        assertFalse(check(m).isEmpty());
    }
    @Test void rejectsBadConfidenceAndEmptyEvidence() {
        Map<String, Object> m = valid(); m.put("confidence", "CERTAIN"); m.put("evidence", List.of());
        List<String> p = check(m);
        assertTrue(p.contains("confidence must be LOW, MEDIUM or HIGH"));
        assertTrue(p.contains("evidence must cite at least one retrieved source"));
    }
    @Test void acceptsAnExplicitNotEnoughEvidenceReplyOnlyWhenItSaysWhatIsMissing() {
        Map<String, Object> m = valid(); m.put("probableCauses", List.of()); m.put("evidence", List.of()); m.put("runbooks", List.of()); m.put("confidence", "LOW");
        assertEquals(List.of(), check(m));
        assertTrue(InvestigationValidator.isRefusal(m));
        assertFalse(InvestigationValidator.isRefusal(valid()));
        m.put("missingEvidence", List.of());
        assertTrue(check(m).contains("a reply without a cause must say what evidence is missing"));
    }
    @Test void rejectsACauseWithoutItsOwnCitation() {
        Map<String, Object> m = valid(); m.put("probableCauses", List.of(Map.of("cause", "guess", "evidence", List.of())));
        assertTrue(check(m).contains("each probable cause must cite at least one retrieved source"));
    }
    @Test void rejectsUnknownSimilarIncident() { Map<String, Object> m = valid(); m.put("similarIncidents", List.of("INC-999")); assertFalse(check(m).isEmpty()); }
    @Test void rejectsOverlongText() { Map<String, Object> m = valid(); m.put("summary", "x".repeat(2001)); assertFalse(check(m).isEmpty()); }
}
