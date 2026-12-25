package com.incidentops.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import static com.incidentops.ai.AiModelClient.AiProviderException.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** A local HTTP stub plays the provider. This proves our request and our error handling, NOT that the live service accepts them. */
class AnthropicModelClientTest {
    private final ObjectMapper json = new ObjectMapper();
    private HttpServer server;
    private volatile int status = 200;
    private volatile long delayMs = 0;
    private volatile String reply = "{}", requestBody, key, version, path;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            key = exchange.getRequestHeaders().getFirst("x-api-key"); version = exchange.getRequestHeaders().getFirst("anthropic-version");
            path = exchange.getRequestURI().getPath();
            try { Thread.sleep(delayMs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, out.length);
            try (var body = exchange.getResponseBody()) { body.write(out); }
        });
        server.start();
    }
    @AfterEach void stop() { server.stop(0); }

    private AnthropicModelClient client(String apiKey, String effort, long timeoutMs) {
        return new AnthropicModelClient("http://127.0.0.1:" + server.getAddress().getPort() + "/", apiKey, "test-model", effort, 2000, Duration.ofMillis(timeoutMs), json);
    }
    private AiModelClient.AiProviderException.Kind failure(AnthropicModelClient c) {
        return assertThrows(AiModelClient.AiProviderException.class, () -> c.complete("system", "user")).kind();
    }

    @Test void sendsASchemaAndReadsTextAndUsageAndSkipsOtherBlocks() throws Exception {
        reply = "{\"content\":[{\"type\":\"thinking\",\"thinking\":\"hidden\"},{\"type\":\"text\",\"text\":\"{\\\"a\\\":1}\"}],\"stop_reason\":\"end_turn\",\"usage\":{\"input_tokens\":11,\"output_tokens\":7}}";
        AiModelClient.Reply r = client("test-key", "low", 5000).complete("the system prompt", "the user prompt");
        assertEquals(new AiModelClient.Reply("{\"a\":1}", 11, 7), r);
        assertEquals("/v1/messages", path); assertEquals("test-key", key); assertEquals(AnthropicModelClient.API_VERSION, version);
        JsonNode sent = json.readTree(requestBody);
        assertEquals("the system prompt", sent.path("system").asText());
        assertEquals("the user prompt", sent.path("messages").path(0).path("content").asText());
        assertEquals("low", sent.path("output_config").path("effort").asText());
        assertEquals("json_schema", sent.path("output_config").path("format").path("type").asText());
        assertFalse(sent.has("temperature"));
    }
    @Test void theSchemaRequiresExactlyTheKeysTheValidatorChecks() {
        JsonNode schema = json.valueToTree(AnthropicModelClient.schema());
        Set<String> required = new HashSet<>(); schema.path("required").forEach(n -> required.add(n.asText()));
        Set<String> properties = new HashSet<>(); schema.path("properties").fieldNames().forEachRemaining(properties::add);
        assertEquals(InvestigationValidator.KEYS, required);
        assertEquals(InvestigationValidator.KEYS, properties);
        assertFalse(schema.path("additionalProperties").asBoolean(true));
        assertFalse(schema.path("properties").path("probableCauses").path("items").path("additionalProperties").asBoolean(true));
    }
    @Test void aRefusalKeepsItsTokenCountsSoTheCostIsNotLost() throws Exception {
        reply = "{\"content\":[],\"stop_reason\":\"refusal\",\"usage\":{\"input_tokens\":20,\"output_tokens\":1}}";
        assertEquals(new AiModelClient.Reply("", 20, 1), client("test-key", "", 5000).complete("s", "u"));
        assertFalse(json.readTree(requestBody).path("output_config").has("effort"));
    }
    @Test void httpErrorsMapToStableKinds() {
        status = 429; assertEquals(RATE_LIMITED, failure(client("test-key", "", 5000)));
        status = 401; assertEquals(NOT_CONFIGURED, failure(client("test-key", "", 5000)));
        status = 400; assertEquals(UNAVAILABLE, failure(client("test-key", "", 5000)));
        status = 529; assertEquals(UNAVAILABLE, failure(client("test-key", "", 5000)));
    }
    @Test void aSlowReplyIsATimeout() { delayMs = 1500; assertEquals(TIMEOUT, failure(client("test-key", "", 200))); }
    @Test void withoutAKeyNothingIsSent() { assertEquals(NOT_CONFIGURED, failure(client("", "", 5000))); assertNull(requestBody); }
}
