package com.incidentops;

import com.incidentops.entity.*;
import com.incidentops.exception.ApiException;
import com.incidentops.identity.team.*;
import com.incidentops.knowledge.*;
import com.incidentops.repository.UserRepository;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

/** The learned-embedding path on real PostgreSQL + pgvector: V13 column, model separation, re-embedding and an embedding outage. */
@Testcontainers
@SpringBootTest @ActiveProfiles(value = "pgvector-it", inheritProfiles = false)
class LearnedEmbeddingIT {
    static final EmbeddingServerStub SERVER = new EmbeddingServerStub();
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres")).withDatabaseName("incident_ops");
    @DynamicPropertySource static void settings(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("app.knowledge.embedding-provider", () -> "ollama");
        registry.add("app.knowledge.ollama.base-url", SERVER::url);
        registry.add("app.knowledge.ollama.model", () -> "test-embed");
    }
    @Autowired KnowledgeService knowledge; @Autowired JdbcTemplate jdbc; @Autowired UserRepository users;
    @Autowired TeamRepository teams; @Autowired TeamMemberRepository members;
    String actor, team;

    @BeforeEach void seed() {
        SERVER.status = 200;
        var admin = users.save(new User(UUID.randomUUID() + "@example.test", "Admin", "unused", Role.ADMIN));
        var t = teams.save(new Team("Learned " + UUID.randomUUID()));
        members.save(new TeamMember(t.getId(), admin.getId(), Role.ADMIN));
        actor = admin.getId(); team = t.getId();
    }
    private KnowledgeService.DocumentView ingest(String title) {
        return knowledge.ingest(actor, team, new KnowledgeService.IngestRequest(title, KnowledgeService.SourceType.RUNBOOK_MARKDOWN, null,
            "# Pool\nconnection pool exhausted timeout\n## Fix\nrestart one instance at a time"));
    }
    private int found(HybridRanker.Mode mode) { return knowledge.search(actor, team, "connection pool timeout", mode, null, 5).count(); }
    private int count(String where) { return jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_chunks WHERE team_id=? AND " + where, Integer.class, team); }

    @Test void vectorsGoToTheLearnedColumnWithTheirModelName() {
        var doc = ingest("Pool");
        assertThat(doc.embeddingModel()).isEqualTo("ollama/test-embed");
        assertThat(count("embedding_768 IS NOT NULL AND embedding_768_model='ollama/test-embed' AND embedding IS NULL")).isEqualTo(doc.chunkCount());
        assertThat(found(HybridRanker.Mode.VECTOR)).isPositive();
    }
    @Test void reembeddingFillsOldDocumentsOnceAndIsRepeatable() {
        var doc = ingest("Pool");
        jdbc.update("UPDATE knowledge_chunks SET embedding_768=NULL, embedding_768_model=NULL WHERE team_id=?", team); // as if written before V13
        jdbc.update("UPDATE knowledge_documents SET embedding_model='local-hashing-v1' WHERE team_id=?", team);
        assertThat(found(HybridRanker.Mode.VECTOR)).isZero();
        assertThat(knowledge.reembedActiveChunks()).isEqualTo(doc.chunkCount());
        assertThat(found(HybridRanker.Mode.VECTOR)).isPositive();
        assertThat(knowledge.detail(actor, team, doc.id()).document().embeddingModel()).isEqualTo("ollama/test-embed");
        assertThat(knowledge.reembedActiveChunks()).isZero();
    }
    @Test void vectorsFromAnotherModelAreNeverCompared() {
        ingest("Pool");
        jdbc.update("UPDATE knowledge_chunks SET embedding_768_model='ollama/another' WHERE team_id=?", team);
        assertThat(found(HybridRanker.Mode.VECTOR)).isZero();
        knowledge.reembedActiveChunks();
        assertThat(found(HybridRanker.Mode.VECTOR)).isPositive();
    }
    @Test void anEmbeddingOutageFailsLoudlyStoresNothingAndLeavesKeywordSearchWorking() {
        ingest("Pool");
        SERVER.status = 500;
        for (var mode : new HybridRanker.Mode[] { HybridRanker.Mode.VECTOR, HybridRanker.Mode.HYBRID })
            assertThatThrownBy(() -> found(mode)).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("EMBEDDING_UNAVAILABLE"));
        assertThatThrownBy(() -> ingest("Second")).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("EMBEDDING_UNAVAILABLE"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_documents WHERE team_id=?", Integer.class, team)).isEqualTo(1);
        assertThat(found(HybridRanker.Mode.KEYWORD)).isPositive();
    }
}
