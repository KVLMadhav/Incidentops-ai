package com.incidentops.ai;

import java.util.*;

/** Checks a parsed model reply against the required shape and against the sources that were actually retrieved. */
public final class InvestigationValidator {
    public static final Set<String> KEYS = Set.of("summary", "probableCauses", "confidence", "confidenceExplanation", "evidence",
        "recommendedActions", "similarIncidents", "runbooks", "limitations", "missingEvidence");
    public static final Set<String> CONFIDENCE = Set.of("LOW", "MEDIUM", "HIGH");

    private InvestigationValidator() { }

    /** True when a valid reply offers no cause, meaning the model said the sources are not enough. */
    public static boolean isRefusal(Map<String, Object> validReply) { return validReply.get("probableCauses") instanceof List<?> l && l.isEmpty(); }

    /** @return an empty list when valid, otherwise one readable problem per issue */
    public static List<String> validate(Map<String, Object> json, Set<String> allowedSourceIds, Set<String> allowedIncidentNumbers) {
        List<String> problems = new ArrayList<>();
        if (json == null) return List.of("reply is not a JSON object");
        for (String key : json.keySet()) if (!KEYS.contains(key)) problems.add("unexpected key: " + key);
        for (String key : KEYS) if (!json.containsKey(key)) problems.add("missing key: " + key);
        if (!problems.isEmpty()) return problems;
        text(json, "summary", 2000, true, problems);
        text(json, "confidenceExplanation", 1000, true, problems);
        Object conf = json.get("confidence");
        if (!(conf instanceof String c) || !CONFIDENCE.contains(c)) problems.add("confidence must be LOW, MEDIUM or HIGH");
        List<String> evidence = ids(json.get("evidence"), "evidence", allowedSourceIds, problems);
        ids(json.get("runbooks"), "runbooks", allowedSourceIds, problems);
        strings(json.get("recommendedActions"), "recommendedActions", 10, 500, problems);
        strings(json.get("limitations"), "limitations", 10, 500, problems);
        strings(json.get("missingEvidence"), "missingEvidence", 10, 500, problems);
        List<String> similar = strings(json.get("similarIncidents"), "similarIncidents", 10, 60, problems);
        for (String s : similar) if (!allowedIncidentNumbers.contains(s)) problems.add("similarIncidents cites an unknown incident: " + s);
        Object causes = json.get("probableCauses");
        if (!(causes instanceof List<?> list)) problems.add("probableCauses must be an array");
        else {
            if (list.size() > 10) problems.add("probableCauses has more than 10 items");
            // An answer needs evidence. The only reply allowed to cite nothing is an explicit "not enough evidence" that names what is missing.
            if (!list.isEmpty() && evidence.isEmpty()) problems.add("evidence must cite at least one retrieved source");
            if (list.isEmpty() && json.get("missingEvidence") instanceof List<?> missing && missing.isEmpty()) problems.add("a reply without a cause must say what evidence is missing");
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m) || !(m.get("cause") instanceof String cause) || cause.isBlank() || cause.length() > 500) {
                    problems.add("each probable cause needs a cause string up to 500 characters"); continue; }
                for (Object k : m.keySet()) if (!"cause".equals(k) && !"evidence".equals(k)) problems.add("unexpected key in probable cause: " + k);
                if (ids(m.get("evidence"), "probableCauses.evidence", allowedSourceIds, problems).isEmpty()) problems.add("each probable cause must cite at least one retrieved source");
            }
        }
        return problems;
    }

    private static void text(Map<String, Object> json, String key, int max, boolean required, List<String> problems) {
        Object v = json.get(key);
        if (!(v instanceof String s) || (required && s.isBlank()) || s.length() > max) problems.add(key + " must be a non-empty string up to " + max + " characters");
    }

    private static List<String> strings(Object v, String key, int maxItems, int maxLen, List<String> problems) {
        List<String> out = new ArrayList<>();
        if (!(v instanceof List<?> list)) { problems.add(key + " must be an array"); return out; }
        if (list.size() > maxItems) problems.add(key + " has more than " + maxItems + " items");
        for (Object o : list) {
            if (o instanceof String s && !s.isBlank() && s.length() <= maxLen) out.add(s);
            else problems.add(key + " items must be non-empty strings up to " + maxLen + " characters");
        }
        return out;
    }

    private static List<String> ids(Object v, String key, Set<String> allowed, List<String> problems) {
        List<String> out = strings(v, key, 20, 64, problems);
        for (String id : out) if (!allowed.contains(id)) problems.add(key + " cites a source that was not retrieved for this request: " + id);
        return out;
    }
}
