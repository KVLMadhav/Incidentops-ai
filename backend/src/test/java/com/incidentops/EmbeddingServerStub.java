package com.incidentops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.incidentops.knowledge.HashingEmbeddingClient;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Speaks the Ollama /api/embed protocol but returns 768-number HASHING vectors. It proves our wiring, storage and error handling.
 * It says nothing about retrieval quality; evals/ measures that against the real model.
 */
public final class EmbeddingServerStub implements AutoCloseable {
    public final List<String> inputs = new CopyOnWriteArrayList<>();
    public final List<Integer> batches = new CopyOnWriteArrayList<>();
    public volatile int status = 200;
    public volatile int dimension = 768;
    private final HttpServer server;

    public EmbeddingServerStub() {
        ObjectMapper json = new ObjectMapper();
        try { server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); }
        catch (java.io.IOException e) { throw new IllegalStateException(e); }
        server.createContext("/api/embed", exchange -> {
            JsonNode request = json.readTree(exchange.getRequestBody().readAllBytes());
            List<float[]> rows = new ArrayList<>();
            for (JsonNode text : request.path("input")) { inputs.add(text.asText()); rows.add(new HashingEmbeddingClient(dimension).embed(text.asText())); }
            batches.add(rows.size());
            byte[] out = (status == 200 ? json.writeValueAsString(Map.of("model", request.path("model").asText(), "embeddings", rows)) : "{\"error\":\"down\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            try (var body = exchange.getResponseBody()) { body.write(out); }
        });
        server.start();
    }
    public String url() { return "http://127.0.0.1:" + server.getAddress().getPort(); }
    @Override public void close() { server.stop(0); }
}
