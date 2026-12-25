package com.incidentops.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.incidentops.knowledge.EmbeddingClient;
import com.incidentops.knowledge.HashingEmbeddingClient;
import com.incidentops.knowledge.OllamaEmbeddingClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.time.Duration;

@Configuration
public class AiConfig {
    /**
     * hashing: local word overlap, 64 numbers, column vector(64) from V12. ollama: learned model, 768 numbers, column vector(768) from V13.
     * An unknown name stops the start-up, so a typing mistake can never select the wrong vectors quietly.
     */
    @Bean EmbeddingClient embeddingClient(@Value("${app.knowledge.embedding-provider:hashing}") String provider,
                                          @Value("${app.knowledge.embedding-dimension:64}") int hashingDimension,
                                          @Value("${app.knowledge.ollama.base-url:http://localhost:11434}") String baseUrl,
                                          @Value("${app.knowledge.ollama.model:nomic-embed-text}") String model,
                                          @Value("${app.knowledge.ollama.timeout-ms:60000}") long timeoutMs) {
        return switch (provider.toLowerCase(java.util.Locale.ROOT)) {
            case "hashing" -> new HashingEmbeddingClient(hashingDimension);
            case "ollama" -> new OllamaEmbeddingClient(baseUrl, model, 768, Duration.ofMillis(timeoutMs));
            default -> throw new IllegalStateException("Unknown embedding provider: " + provider);
        };
    }

    @Bean AiModelClient aiModelClient(@Value("${app.ai.provider:none}") String provider,
                                      @Value("${app.ai.http.base-url:}") String baseUrl,
                                      @Value("${app.ai.http.api-key:}") String apiKey,
                                      @Value("${app.ai.http.model:}") String model,
                                      @Value("${app.ai.anthropic.base-url:https://api.anthropic.com}") String anthropicUrl,
                                      @Value("${app.ai.anthropic.api-key:}") String anthropicKey,
                                      @Value("${app.ai.anthropic.model:}") String anthropicModel,
                                      @Value("${app.ai.anthropic.effort:}") String effort,
                                      @Value("${app.ai.anthropic.max-tokens:8000}") int maxTokens,
                                      @Value("${app.ai.timeout-ms:20000}") long timeoutMs, ObjectMapper json) {
        return switch (provider.toLowerCase()) {
            case "fake" -> new FakeAiModelClient();
            case "http" -> new HttpAiModelClient(baseUrl, apiKey, model, Duration.ofMillis(timeoutMs), json);
            case "anthropic" -> new AnthropicModelClient(anthropicUrl, anthropicKey, anthropicModel, effort, maxTokens, Duration.ofMillis(timeoutMs), json);
            default -> new DisabledAiModelClient();
        };
    }
}
