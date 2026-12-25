package com.incidentops.knowledge;

import java.util.List;

/** Turns text into a fixed-size vector. Implementations must always return exactly {@link #dimension()} values. */
public interface EmbeddingClient {
    int dimension();
    String modelName();
    /** Vector for text that is stored. */
    float[] embed(String text);
    /** Vector for a question. Some models are trained with a different prefix for questions; the default treats both the same. */
    default float[] embedQuery(String text) { return embed(text); }
    /** Vectors for many stored texts, in the same order. Network clients override this to send batches. */
    default List<float[]> embedAll(List<String> texts) { return texts.stream().map(this::embed).toList(); }

    class EmbeddingException extends RuntimeException {
        public EmbeddingException(String message) { super(message); }
    }

    /** The embedding server is down or misconfigured: a temporary failure, not a problem with the text. */
    class EmbeddingUnavailableException extends RuntimeException {
        public EmbeddingUnavailableException(String message, Throwable cause) { super(message, cause); }
    }

    /** Rejects a vector of the wrong size instead of letting it be stored or compared. */
    static float[] requireDimension(float[] vector, int expected) {
        if (vector == null || vector.length != expected) {
            throw new EmbeddingException("Embedding has " + (vector == null ? 0 : vector.length) + " dimensions, expected " + expected);
        }
        for (float v : vector) if (Float.isNaN(v) || Float.isInfinite(v)) throw new EmbeddingException("Embedding contains an invalid number");
        return vector;
    }

    /** pgvector text form, for example [0.1,0.2]. */
    static String toLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(Float.toString(vector[i]));
        }
        return sb.append(']').toString();
    }
}
