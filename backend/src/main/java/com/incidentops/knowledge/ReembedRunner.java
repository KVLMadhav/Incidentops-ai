package com.incidentops.knowledge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Re-embedding command: start the API once with KNOWLEDGE_REEMBED_ON_START=true after changing the embedding provider or model.
 * It is safe to repeat: chunks that already have a vector from the current model are skipped.
 */
@Component
@ConditionalOnProperty(name = "app.knowledge.reembed-on-start", havingValue = "true")
public class ReembedRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ReembedRunner.class);
    private final KnowledgeService knowledge;
    public ReembedRunner(KnowledgeService knowledge) { this.knowledge = knowledge; }

    @Override public void run(ApplicationArguments args) {
        int updated = knowledge.reembedActiveChunks();
        log.info("re-embedding finished updatedChunks={}", updated);
    }
}
