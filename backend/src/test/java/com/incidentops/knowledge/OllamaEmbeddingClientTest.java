package com.incidentops.knowledge;

import com.incidentops.EmbeddingServerStub;
import org.junit.jupiter.api.*;
import java.time.Duration;
import java.util.*;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

class OllamaEmbeddingClientTest {
    private final EmbeddingServerStub server = new EmbeddingServerStub();
    private OllamaEmbeddingClient client() { return new OllamaEmbeddingClient(server.url() + "/", "test-embed", 768, Duration.ofSeconds(5)); }
    @AfterEach void stop() { server.close(); }

    @Test void storedTextAndQuestionsGetTheirOwnPrefix() {
        assertEquals(768, client().embed("pool exhausted").length);
        client().embedQuery("pool exhausted");
        assertEquals(List.of("search_document: pool exhausted", "search_query: pool exhausted"), server.inputs);
        assertEquals("ollama/test-embed", client().modelName());
    }
    @Test void manyTextsGoOutInBatchesAndKeepTheirOrder() {
        List<String> texts = IntStream.range(0, 40).mapToObj(i -> "runbook number" + i).toList();
        List<float[]> all = client().embedAll(texts);
        assertEquals(List.of(16, 16, 8), server.batches);
        assertArrayEquals(client().embed("runbook number37"), all.get(37));
    }
    @Test void aFailingOrMissingServerIsUnavailableNotABadText() {
        server.status = 404; // Ollama answers 404 when the model was never pulled
        assertThrows(EmbeddingClient.EmbeddingUnavailableException.class, () -> client().embed("words"));
        var nobody = new OllamaEmbeddingClient("http://127.0.0.1:1", "test-embed", 768, Duration.ofSeconds(2));
        assertThrows(EmbeddingClient.EmbeddingUnavailableException.class, () -> nobody.embed("words"));
    }
    @Test void aModelWithAnotherVectorSizeIsRejected() {
        server.dimension = 384;
        assertThrows(EmbeddingClient.EmbeddingException.class, () -> client().embed("words"));
    }
    @Test void textWithoutWordsNeverReachesTheServer() {
        assertThrows(EmbeddingClient.EmbeddingException.class, () -> client().embedQuery("??? !!!"));
        assertTrue(server.inputs.isEmpty());
    }
}
