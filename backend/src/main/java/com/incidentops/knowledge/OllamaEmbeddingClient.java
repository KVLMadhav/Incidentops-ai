package com.incidentops.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.*;

/**
 * Learned embeddings from a local Ollama server (POST /api/embed). No key and no cost per call.
 * The default model, nomic-embed-text, was trained with a different prefix for stored text and for questions, so both are added here.
 * A server that is down or has not pulled the model gives {@link EmbeddingUnavailableException}: it never falls back to hashing
 * silently, because hashing vectors and learned vectors cannot be compared.
 */
public final class OllamaEmbeddingClient implements EmbeddingClient {
    static final int BATCH = 16;
    private static final String DOCUMENT = "search_document: ", QUERY = "search_query: ";
    private final RestClient http;
    private final String model;
    private final int dimension;

    public OllamaEmbeddingClient(String baseUrl, String model, int dimension, Duration timeout) {
        if (baseUrl == null || baseUrl.isBlank() || model == null || model.isBlank())
            throw new IllegalArgumentException("Ollama needs a base URL and a model name");
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(timeout);
        this.http = RestClient.builder().baseUrl(baseUrl.replaceAll("/+$", "")).requestFactory(factory).build();
        this.model = model; this.dimension = dimension;
    }

    @Override public int dimension() { return dimension; }
    @Override public String modelName() { return "ollama/" + model; }
    @Override public float[] embed(String text) { return call(List.of(DOCUMENT + words(text))).get(0); }
    @Override public float[] embedQuery(String text) { return call(List.of(QUERY + words(text))).get(0); }

    @Override public List<float[]> embedAll(List<String> texts) {
        List<float[]> out = new ArrayList<>();
        for (int from = 0; from < texts.size(); from += BATCH)
            out.addAll(call(texts.subList(from, Math.min(from + BATCH, texts.size())).stream().map(t -> DOCUMENT + words(t)).toList()));
        return out;
    }

    private static String words(String text) {
        if (text == null || !text.matches("(?s).*[\\p{L}\\p{N}].*")) throw new EmbeddingException("Text has no embeddable words");
        return text;
    }

    private List<float[]> call(List<String> input) {
        JsonNode body;
        try {
            // truncate=false: an oversized chunk must fail loudly instead of being stored with its end missing.
            body = http.post().uri("/api/embed").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("model", model, "input", input, "truncate", false)).retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            throw new EmbeddingUnavailableException("The embedding server could not embed the text", e);
        }
        JsonNode rows = body == null ? null : body.get("embeddings");
        if (rows == null || rows.size() != input.size()) throw new EmbeddingUnavailableException("The embedding server returned an unexpected reply", null);
        List<float[]> out = new ArrayList<>();
        for (JsonNode row : rows) {
            float[] v = new float[row.size()];
            for (int i = 0; i < v.length; i++) v[i] = (float) row.get(i).asDouble();
            out.add(EmbeddingClient.requireDimension(v, dimension));
        }
        return out;
    }
}
