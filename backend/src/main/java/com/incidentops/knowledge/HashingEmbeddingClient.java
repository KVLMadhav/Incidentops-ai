package com.incidentops.knowledge;

import java.util.Locale;
import java.util.Set;

/**
 * Deterministic local embedding: hashes words and character trigrams into a fixed number of buckets and L2-normalises.
 * Texts that share words or word stems get similar vectors. It is NOT a learned model and does not understand meaning; it needs no network or key,
 * so tests and demos are repeatable. {@link OllamaEmbeddingClient} is the learned alternative.
 */
public final class HashingEmbeddingClient implements EmbeddingClient {
    public static final String MODEL = "local-hashing-v1";
    private static final Set<String> STOP = Set.of("the", "and", "for", "are", "was", "with", "that", "this", "from", "have", "has", "not", "you", "your", "into", "then");
    private final int dimension;

    public HashingEmbeddingClient(int dimension) {
        if (dimension < 8 || dimension > 4096) throw new IllegalArgumentException("dimension must be between 8 and 4096");
        this.dimension = dimension;
    }

    @Override public int dimension() { return dimension; }
    @Override public String modelName() { return MODEL; }

    @Override public float[] embed(String text) {
        if (text == null) throw new EmbeddingException("text is required");
        float[] v = new float[dimension];
        boolean any = false;
        for (String token : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (token.length() < 2 || STOP.contains(token)) continue;
            any = true;
            add(v, token, 1.0f);
            if (token.length() >= 4) for (int i = 0; i + 3 <= token.length(); i++) add(v, "#" + token.substring(i, i + 3), 0.3f);
        }
        if (!any) throw new EmbeddingException("Text has no embeddable words");
        double norm = 0;
        for (float x : v) norm += (double) x * x;
        norm = Math.sqrt(norm);
        if (norm == 0) throw new EmbeddingException("Text has no embeddable words");
        for (int i = 0; i < v.length; i++) v[i] = (float) (v[i] / norm);
        return EmbeddingClient.requireDimension(v, dimension);
    }

    private void add(float[] v, String feature, float weight) {
        int h = 0x811C9DC5;
        for (int i = 0; i < feature.length(); i++) { h ^= feature.charAt(i); h *= 0x01000193; }
        int bucket = Math.floorMod(h, dimension);
        v[bucket] += ((h >>> 31) == 0 ? 1 : -1) * weight;
    }

    public static double cosine(float[] a, float[] b) {
        double dot = 0;
        for (int i = 0; i < a.length; i++) dot += (double) a[i] * b[i];
        return dot;
    }
}
