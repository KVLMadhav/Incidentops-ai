package com.incidentops.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Live provider speaking the common "chat completions" JSON API. It is only created when app.ai.provider=http and a key is set.
 * It has bounded connect and response timeouts, never logs prompts, keys or response bodies, and was NOT exercised against a real service.
 */
public final class HttpAiModelClient implements AiModelClient {
    private final String baseUrl, apiKey, model;
    private final Duration timeout;
    private final ObjectMapper json;
    private final HttpClient http;

    public HttpAiModelClient(String baseUrl, String apiKey, String model, Duration timeout, ObjectMapper json) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.apiKey = apiKey == null ? "" : apiKey;
        this.model = model == null ? "" : model;
        this.timeout = timeout; this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    @Override public String providerName() { return "http"; }
    @Override public String modelName() { return model; }
    @Override public boolean isFake() { return false; }

    @Override public Reply complete(String systemPrompt, String userPrompt) throws AiProviderException {
        if (baseUrl.isBlank() || apiKey.isBlank() || model.isBlank())
            throw new AiProviderException(AiProviderException.Kind.NOT_CONFIGURED, "Live AI provider is not fully configured");
        try {
            String body = json.writeValueAsString(Map.of("model", model, "temperature", 0,
                "messages", List.of(Map.of("role", "system", "content", systemPrompt), Map.of("role", "user", "content", userPrompt)),
                "response_format", Map.of("type", "json_object")));
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions")).timeout(timeout)
                .header("Authorization", "Bearer " + apiKey).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 429) throw new AiProviderException(AiProviderException.Kind.RATE_LIMITED, "Provider rate limit reached");
            if (response.statusCode() >= 400) throw new AiProviderException(AiProviderException.Kind.UNAVAILABLE, "Provider returned HTTP " + response.statusCode());
            JsonNode reply = json.readTree(response.body()), usage = reply.path("usage"), content = reply.path("choices").path(0).path("message").path("content");
            if (!content.isTextual() || content.asText().isBlank()) throw new AiProviderException(AiProviderException.Kind.UNAVAILABLE, "Provider returned no content");
            return new Reply(content.asText(), tokens(usage, "prompt_tokens"), tokens(usage, "completion_tokens"));
        } catch (HttpTimeoutException e) {
            throw new AiProviderException(AiProviderException.Kind.TIMEOUT, "Provider did not answer in time");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiProviderException(AiProviderException.Kind.UNAVAILABLE, "Request interrupted");
        } catch (IOException | IllegalArgumentException e) {
            throw new AiProviderException(AiProviderException.Kind.UNAVAILABLE, "Provider could not be reached");
        }
    }

    private static Integer tokens(JsonNode usage, String field) { return usage.path(field).isInt() ? usage.path(field).asInt() : null; }
}
