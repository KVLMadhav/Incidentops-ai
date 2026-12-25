package com.incidentops.knowledge;

import java.util.*;

/**
 * Combines keyword and vector results into one ranking.
 * keywordNorm = rawKeyword / maxRawKeyword (0..1). vectorNorm = clamp(cosine similarity, 0, 1).
 * hybrid = wKeyword * keywordNorm + (1 - wKeyword) * vectorNorm. A chunk missing from one list scores 0 for that part.
 * Ties break on chunk id so the order is deterministic.
 */
public final class HybridRanker {
    public enum Mode { KEYWORD, VECTOR, HYBRID }
    public static final double HYBRID_KEYWORD_WEIGHT = 0.4;

    public record Scored(String id, double score) { }
    public record Ranked(String id, double keywordRaw, double vectorRaw, double keywordNorm, double vectorNorm, double hybrid) { }

    private HybridRanker() { }

    public static List<Ranked> rank(Mode mode, List<Scored> keyword, List<Scored> vector, int limit) {
        return rank(mode, keyword, vector, limit, HYBRID_KEYWORD_WEIGHT);
    }

    public static List<Ranked> rank(Mode mode, List<Scored> keyword, List<Scored> vector, int limit, double keywordWeight) {
        if (!(keywordWeight >= 0 && keywordWeight <= 1)) throw new IllegalArgumentException("keywordWeight must be between 0 and 1");
        if (limit < 1) throw new IllegalArgumentException("limit must be positive");
        double wk = mode == Mode.VECTOR ? 0 : mode == Mode.KEYWORD ? 1 : keywordWeight;
        double wv = 1 - wk;
        double max = 0;
        Map<String, double[]> byId = new HashMap<>();
        for (Scored s : keyword) { max = Math.max(max, s.score()); byId.computeIfAbsent(s.id(), k -> new double[2])[0] = s.score(); }
        for (Scored s : vector) byId.computeIfAbsent(s.id(), k -> new double[2])[1] = s.score();
        List<Ranked> out = new ArrayList<>();
        for (var e : byId.entrySet()) {
            double kRaw = e.getValue()[0], vRaw = e.getValue()[1];
            double kNorm = max > 0 ? Math.max(0, kRaw) / max : 0;
            double vNorm = Math.min(1, Math.max(0, vRaw));
            double hybrid = wk * kNorm + wv * vNorm;
            if (hybrid > 0) out.add(new Ranked(e.getKey(), kRaw, vRaw, kNorm, vNorm, hybrid));
        }
        out.sort(Comparator.comparingDouble(Ranked::hybrid).reversed().thenComparing(Ranked::id));
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }
}
