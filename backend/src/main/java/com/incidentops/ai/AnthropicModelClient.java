package com.incidentops.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/**
 * Live provider speaking the Anthropic Messages API with structured output: the API is given the JSON schema of the answer.
 * The schema only fixes the shape. {@link InvestigationValidator} still checks every length and every citation, because the API
 * cannot know which chunks were retrieved. Prompts, replies and the key are never logged.
 */
public final class AnthropicModelClient implements AiModelClient {
    static final String API_VERSION = "2026-10-21";
    private final String baseUrl, apiKey, model, effort;
    private final int maxTokens;
    private final Duration timeout;
    private final ObjectMapper json;
    private final HttpClient http;

    public AnthropicModelClient(String baseUrl, String apiKey, String model, String effort, int maxTokens, Duration timeout, ObjectMapper json) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.apiKey = apiKey == null ? "" : apiKey;
        this.model = model == null ? "" : model;
        this.effort = effort == null ? "" : effort;
        this.maxTokens = maxTokens; this.timeout = timeout; this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @Override public String providerName() { return "anthropic"; }
    @Override public String modelName() { return model; }
    @Override public boolean isFake() { return false; }

    @Override public Reply complete(String systemPrompt, String userPrompt) throws AiProviderException {
        if (baseUrl.isBlank() || apiKey.isBlank() || model.isBlank())
            throw new AiProviderException(AiProviderException.Kind.NOT_CONFIGURED, "Live AI provider is not fully configured");
        try {
            Map<String, Object> output = new LinkedHashMap<>();
            if (!effort.isBlank()) output.put("effort", effort);
            output.put("format", Map.of("type", "json_schema", "schema", schema()));
            String body = json.writeValueAsString(Map.of("model", model, "max_tokens", maxTokens, "system", systemPrompt,
                "messages", List.of(Map.of("role", "user", "content", userPrompt)), "output_config", output));
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/messages")).timeout(timeout)
                .header("x-api-key", apiKey).header("anthropic-version", API_VERSION).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status == 429) throw new AiProviderException(AiProviderException.Kind.RATE_LIMITED, "Provider rate limit reached");
            if (status == 401 || status == 403) throw new AiProviderException(AiProviderException.Kind.NOT_CONFIGURED, "Provider rejected the API key");
            if (status >= 400) throw new AiProviderException(AiProviderException.Kind.UNAVAILABLE, "Provider returned HTTP " + status);
            JsonNode reply = json.readTree(response.body());
            // A refusal or a reply cut at max_tokens was still paid for, so return it: validation rejects it and its tokens are stored.
            StringBuilder text = new StringBuilder();
            for (JsonNode block : reply.path("content")) if ("text".equals(block.path("type").asText())) text.append(block.path("text").asText());
            JsonNode usage = reply.path("usage");
            return new Reply(text.toString(), tokens(usage, "input_tokens"), tokens(usage, "output_tokens"));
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

    /** The same ten keys as {@link InvestigationValidator#KEYS}. Length and item limits are not enforced by the API, so they live in the validator. */
    static Map<String, Object> schema() {
        Map<String, Object> text = Map.of("type", "string"), texts = Map.of("type", "array", "items", text);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("summary", text);
        p.put("probableCauses", Map.of("type", "array", "items", object(Map.of("cause", text, "evidence", texts))));
        p.put("confidence", Map.of("type", "string", "enum", List.of("LOW", "MEDIUM", "HIGH")));
        p.put("confidenceExplanation", text);
        for (String key : List.of("evidence", "recommendedActions", "similarIncidents", "runbooks", "limitations", "missingEvidence")) p.put(key, texts);
        return object(p);
    }

    private static Map<String, Object> object(Map<String, Object> properties) {
        return Map.of("type", "object", "properties", properties, "required", List.copyOf(properties.keySet()), "additionalProperties", false);
    }
}
