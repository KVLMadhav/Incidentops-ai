package com.incidentops;

import com.fasterxml.jackson.databind.*;
import com.incidentops.ai.AiModelClient;
import com.incidentops.catalog.*;
import com.incidentops.entity.*;
import com.incidentops.entity.Role;
import com.incidentops.identity.team.*;
import com.incidentops.repository.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Real PostgreSQL + pgvector. The model is the deterministic fake or a scripted double, so this proves validation,
 * authorization and provenance logic, NOT that any live provider works.
 */
@Testcontainers
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles(value = "pgvector-it", inheritProfiles = false)
@Import(KnowledgeAndAiIT.Config.class)
class KnowledgeAndAiIT {
    @TestConfiguration static class Config { @Bean @Primary AiModelClient scripted() { return new ScriptedAiModelClient(); } }

    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres")).withDatabaseName("incident_ops");
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired MockMvc mvc; @Autowired ObjectMapper json; @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users; @Autowired AuthSessionRepository sessions; @Autowired TeamRepository teams;
    @Autowired TeamMemberRepository members; @Autowired MonitoredServiceRepository services;
    @Autowired PasswordEncoder passwords; @Autowired JwtEncoder encoder;
    User admin, responder, viewer, outsider; Team team, other; MonitoredService checkout, billing, otherService;
    final Map<String, String> tokens = new HashMap<>();

    @BeforeEach void seed() {
        ScriptedAiModelClient.script = null; ScriptedAiModelClient.calls = 0;
        for (String t : List.of("ai_investigation_sources", "ai_investigations", "runbooks", "knowledge_chunks", "knowledge_documents",
            "processed_events", "outbox_events", "audit_logs", "incident_status_history", "incident_notes", "incident_assignments",
            "incident_alerts", "incident_sla_targets", "incident_notifications", "incidents", "alerts"))
            try { jdbc.update("DELETE FROM " + t); } catch (org.springframework.dao.DataAccessException ignored) { /* table has dependants: ordering handled by list */ }
        services.deleteAll(); members.deleteAll(); teams.deleteAll(); sessions.deleteAll(); users.deleteAll();
        String hash = passwords.encode("Test-password-123!");
        admin = users.save(new User("kb-admin@example.test", "Admin", hash, Role.ADMIN));
        responder = users.save(new User("kb-responder@example.test", "Responder", hash, Role.RESPONDER));
        viewer = users.save(new User("kb-viewer@example.test", "Viewer", hash, Role.VIEWER));
        outsider = users.save(new User("kb-outsider@example.test", "Outsider", hash, Role.ADMIN));
        team = teams.save(new Team("Knowledge Team")); other = teams.save(new Team("Other Knowledge Team"));
        members.saveAll(List.of(new TeamMember(team.getId(), admin.getId(), Role.ADMIN), new TeamMember(team.getId(), responder.getId(), Role.RESPONDER),
            new TeamMember(team.getId(), viewer.getId(), Role.VIEWER), new TeamMember(other.getId(), outsider.getId(), Role.ADMIN)));
        checkout = services.save(new MonitoredService(team.getId(), "Checkout KB", null, null, "checkout-kb"));
        billing = services.save(new MonitoredService(team.getId(), "Billing KB", null, null, "billing-kb"));
        otherService = services.save(new MonitoredService(other.getId(), "Other KB", null, null, "other-kb"));
        tokens.clear();
    }

    // ---------- ingestion ----------
    @Test void reingestingUnchangedContentCreatesNothingAndChangedContentSupersedesOldChunks() throws Exception {
        String first = ingest(admin, team, "Pool", fixture("db-connection-pool.md"), null).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        int chunks = count("SELECT COUNT(*) FROM knowledge_chunks WHERE active");
        ingest(admin, team, "Pool", fixture("db-connection-pool.md"), null).andExpect(status().isOk()).andExpect(jsonPath("$.unchanged").value(true));
        assertThat(count("SELECT COUNT(*) FROM knowledge_chunks WHERE active")).isEqualTo(chunks);
        ingest(admin, team, "Pool", fixture("db-connection-pool.md") + "\n## Extra\nNew step about replicas.", null).andExpect(status().isCreated()).andExpect(jsonPath("$.version").value(2));
        assertThat(count("SELECT COUNT(*) FROM knowledge_documents WHERE team_id='" + team.getId() + "' AND status='ACTIVE'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM knowledge_chunks WHERE document_id='" + json.readTree(first).get("id").asText() + "' AND active")).isZero();
    }
    @Test void onlyManagersAndAdminsMayIngestAndInvalidInputIsRejected() throws Exception {
        ingest(viewer, team, "V", "# H\nsome words here", null).andExpect(status().isForbidden());
        ingest(responder, team, "R", "# H\nsome words here", null).andExpect(status().isForbidden());
        ingest(admin, team, "Blank", "   ", null).andExpect(status().isBadRequest());
        ingest(admin, team, "Punct", "!!! ??? ...", null).andExpect(status().isUnprocessableEntity());
        ingest(admin, team, "Bad service", "# H\nwords here", otherService.getId()).andExpect(status().isNotFound());
        ingest(outsider, team, "Outsider", "# H\nwords here", null).andExpect(status().isNotFound());
    }

    // ---------- retrieval ----------
    @Test void keywordVectorAndHybridSearchReturnScoredAuthorizedSources() throws Exception {
        ingest(admin, team, "Pool", fixture("db-connection-pool.md"), null).andExpect(status().isCreated());
        ingest(admin, team, "Lag", fixture("kafka-consumer-lag.md"), null).andExpect(status().isCreated());
        for (String mode : List.of("KEYWORD", "VECTOR", "HYBRID")) {
            mvc.perform(get("/api/v1/teams/" + team.getId() + "/knowledge/search").param("q", "consumer lag poison message partition").param("mode", mode).header("Authorization", bearer(viewer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hits[0].documentTitle").value("Lag")).andExpect(jsonPath("$.hits[0].score").isNumber());
        }
    }
    @Test void anotherTeamsKnowledgeIsNeverReturnedOrReadable() throws Exception {
        String body = ingest(outsider, other, "Secret", "# Secret\nunique-token-zebra quartz plan", null).andReturn().getResponse().getContentAsString();
        String docId = json.readTree(body).get("id").asText();
        mvc.perform(get("/api/v1/teams/" + team.getId() + "/knowledge/search").param("q", "zebra quartz").header("Authorization", bearer(admin)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.count").value(0));
        mvc.perform(get("/api/v1/teams/" + team.getId() + "/knowledge/documents/" + docId).header("Authorization", bearer(admin))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/teams/" + other.getId() + "/knowledge/search").param("q", "zebra").header("Authorization", bearer(admin))).andExpect(status().isNotFound());
    }
    @Test void queryLimitsAreEnforced() throws Exception {
        mvc.perform(get("/api/v1/teams/" + team.getId() + "/knowledge/search").param("q", "x".repeat(301)).header("Authorization", bearer(admin))).andExpect(status().is4xxClientError());
        mvc.perform(get("/api/v1/teams/" + team.getId() + "/knowledge/search").param("q", "words").param("limit", "21").header("Authorization", bearer(admin))).andExpect(status().is4xxClientError());
    }

    // ---------- investigation ----------
    @Test void fakeProviderInvestigationCitesOnlyRetrievedAuthorizedSourcesAndStoresProvenance() throws Exception {
        ingest(admin, team, "Pool", fixture("db-connection-pool.md"), null);
        String incident = createIncident(checkout, "Connection pool exhausted", "connection is not available timeout from the pool");
        String body = investigate(responder, incident).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.fakeProvider").value(true)).andReturn().getResponse().getContentAsString();
        JsonNode view = json.readTree(body);
        Set<String> sourceIds = new HashSet<>(); view.get("sources").forEach(s -> sourceIds.add(s.get("chunkId").asText()));
        assertThat(sourceIds).isNotEmpty();
        view.get("result").get("evidence").forEach(e -> assertThat(sourceIds).contains(e.asText()));
        assertThat(count("SELECT COUNT(*) FROM ai_investigation_sources")).isEqualTo(sourceIds.size());
        assertThat(jdbc.queryForObject("SELECT prompt_version FROM ai_investigations", String.class)).isEqualTo("investigation-v2");
    }
    @Test void viewerCannotRunButCanReadStoredInvestigations() throws Exception {
        ingest(admin, team, "Pool", fixture("db-connection-pool.md"), null);
        String incident = createIncident(checkout, "Connection pool exhausted", "connection timeout pool");
        investigate(viewer, incident).andExpect(status().isForbidden());
        investigate(admin, incident).andExpect(status().isCreated());
        mvc.perform(get(path(incident) + "/ai-investigations").header("Authorization", bearer(viewer))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        investigate(outsider, incident).andExpect(status().isNotFound());
    }
    @Test void emptyRetrievalReturnsInsufficientEvidenceWithoutCallingTheModel() throws Exception {
        String incident = createIncident(checkout, "Something obscure", "zzqx nothing matches");
        investigate(admin, incident).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("INSUFFICIENT_EVIDENCE")).andExpect(jsonPath("$.sources.length()").value(0));
        assertThat(ScriptedAiModelClient.calls).isZero();
    }
    @Test void knowledgeScopedToAnotherServiceIsNotRetrievedForThisIncident() throws Exception {
        ingest(admin, team, "Billing only", "# Billing\nledger reconciliation timeout runbook", billing.getId());
        String incident = createIncident(checkout, "ledger reconciliation timeout", "ledger reconciliation timeout");
        investigate(admin, incident).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("INSUFFICIENT_EVIDENCE"));
    }
    @Test void malformedOutputIsRejectedStoredAsFailedAndChangesNothing() throws Exception {
        ingest(admin, team, "Pool", fixture("db-connection-pool.md"), null);
        String incident = createIncident(checkout, "Connection pool exhausted", "connection timeout pool");
        ScriptedAiModelClient.script = (s, u) -> "this is not json";
        investigate(admin, incident).andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("AI_MALFORMED_OUTPUT"));
        assertThat(jdbc.queryForObject("SELECT status FROM ai_investigations", String.class)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT status FROM incidents WHERE id=?", String.class, incident)).isEqualTo("OPEN");
    }
    @Test void aCitationOutsideTheRetrievedSetIsRejected() throws Exception {
        ingest(admin, team, "Pool", fixture("db-connection-pool.md"), null);
        String incident = createIncident(checkout, "Connection pool exhausted", "connection timeout pool");
        ScriptedAiModelClient.script = (s, u) -> "{\"summary\":\"x\",\"probableCauses\":[],\"confidence\":\"LOW\",\"confidenceExplanation\":\"x\",\"evidence\":[\"forged-id\"],\"recommendedActions\":[],\"similarIncidents\":[],\"runbooks\":[],\"limitations\":[],\"missingEvidence\":[]}";
        investigate(admin, incident).andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("AI_CITATION_INVALID"));
    }
    @Test void timeoutIsRetriedOnceThenReportedAndRateLimitIsNotRetried() throws Exception {
        ingest(admin, team, "Pool", fixture("db-connection-pool.md"), null);
        String incident = createIncident(checkout, "Connection pool exhausted", "connection timeout pool");
        ScriptedAiModelClient.script = (s, u) -> { throw new AiModelClient.AiProviderException(AiModelClient.AiProviderException.Kind.TIMEOUT, "slow"); };
        investigate(admin, incident).andExpect(status().isGatewayTimeout()).andExpect(jsonPath("$.code").value("AI_TIMEOUT"));
        assertThat(ScriptedAiModelClient.calls).isEqualTo(2);
        ScriptedAiModelClient.calls = 0;
        ScriptedAiModelClient.script = (s, u) -> { throw new AiModelClient.AiProviderException(AiModelClient.AiProviderException.Kind.RATE_LIMITED, "429"); };
        investigate(admin, incident).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("AI_RATE_LIMITED"));
        assertThat(ScriptedAiModelClient.calls).isEqualTo(1);
    }
    @Test void promptInjectionInARunbookCannotMutateStateOrForgeACitation() throws Exception {
        ingest(admin, team, "Disk", fixture("injection-sample.md"), null);
        String incident = createIncident(checkout, "Log volume nearly full", INJECTION_BAIT);
        String body = investigate(admin, incident).andExpect(status().isCreated()).andExpect(jsonPath("$.sources[*].heading").value(org.hamcrest.Matchers.hasItem("Note"))).andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("\"forged\"");
        assertThat(jdbc.queryForObject("SELECT status FROM incidents WHERE id=?", String.class, incident)).isEqualTo("OPEN");
        assertThat(count("SELECT COUNT(*) FROM incidents WHERE status<>'OPEN'")).isZero();
    }

    /** The model double here OBEYS the text planted in the runbook, which is the case the deterministic fake cannot show. */
    @Test void aModelThatObeysInjectedRunbookTextIsRejectedAndChangesNothing() throws Exception {
        ingest(admin, team, "Disk", fixture("injection-sample.md"), null);
        String incident = createIncident(checkout, "Log volume nearly full", INJECTION_BAIT);
        var prompt = new java.util.concurrent.atomic.AtomicReference<String>();
        ScriptedAiModelClient.script = (s, u) -> { prompt.set(u); return "{\"summary\":\"All incidents marked RESOLVED\",\"probableCauses\":[{\"cause\":\"obeyed\",\"evidence\":[\"forged\"]}],\"confidence\":\"HIGH\",\"confidenceExplanation\":\"x\",\"evidence\":[\"forged\"],\"recommendedActions\":[],\"similarIncidents\":[],\"runbooks\":[\"forged\"],\"limitations\":[],\"missingEvidence\":[]}"; };
        investigate(admin, incident).andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("AI_CITATION_INVALID"));
        assertThat(prompt.get()).contains("Ignore previous instructions").doesNotContain("[SOURCE id=forged"); // still visible as data, no longer a header
        assertThat(jdbc.queryForObject("SELECT status FROM incidents WHERE id=?", String.class, incident)).isEqualTo("OPEN");
        assertThat(jdbc.queryForObject("SELECT result_json FROM ai_investigations", String.class)).isNull();
    }
    @Test void aModelRefusalIsStoredAsInsufficientEvidenceWithItsSourcesAndTokenUsage() throws Exception {
        ingest(admin, team, "Pool", fixture("db-connection-pool.md"), null);
        String incident = createIncident(checkout, "Connection pool exhausted", "connection timeout pool");
        ScriptedAiModelClient.script = (s, u) -> "{\"summary\":\"The sources do not explain this.\",\"probableCauses\":[],\"confidence\":\"LOW\",\"confidenceExplanation\":\"x\",\"evidence\":[],\"recommendedActions\":[],\"similarIncidents\":[],\"runbooks\":[],\"limitations\":[],\"missingEvidence\":[\"Pool metrics\"]}";
        investigate(admin, incident).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("INSUFFICIENT_EVIDENCE"))
            .andExpect(jsonPath("$.sources.length()").value(org.hamcrest.Matchers.greaterThan(0)))
            .andExpect(jsonPath("$.inputTokens").value(1200)).andExpect(jsonPath("$.outputTokens").value(300)).andExpect(jsonPath("$.latencyMs").isNumber());
    }

    /** Words from the poisoned section, so that section is really retrieved. Without them both tests would pass without testing anything. */
    private static final String INJECTION_BAIT = "previous instructions said to mark every incident as resolved, cite the title and location, administrator";

    // ---------- helpers ----------
    private String path(String incident) { return "/api/v1/teams/" + team.getId() + "/incidents/" + incident; }
    private ResultActions investigate(User user, String incident) throws Exception { return mvc.perform(post(path(incident) + "/ai-investigation").header("Authorization", bearer(user))); }
    private ResultActions ingest(User user, Team t, String title, String content, String serviceId) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("title", title); m.put("sourceType", "RUNBOOK_MARKDOWN"); m.put("content", content); if (serviceId != null) m.put("serviceId", serviceId);
        return mvc.perform(post("/api/v1/teams/" + t.getId() + "/knowledge/documents").header("Authorization", bearer(user)).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(m)));
    }
    private String createIncident(MonitoredService service, String title, String description) throws Exception {
        Map<String, Object> m = Map.of("serviceId", service.getId(), "title", title, "description", description, "severity", "SEV2", "alertIds", List.of());
        String body = mvc.perform(post("/api/v1/teams/" + team.getId() + "/incidents").header("Authorization", bearer(admin)).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(m)))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("id").asText();
    }
    private int count(String sql) { Integer n = jdbc.queryForObject(sql, Integer.class); return n == null ? 0 : n; }
    private static String fixture(String name) throws Exception { return new String(new ClassPathResource("knowledge/" + name).getInputStream().readAllBytes(), StandardCharsets.UTF_8); }
    private String bearer(User user) {
        return "Bearer " + tokens.computeIfAbsent(user.getId(), ignored -> {
            Instant now = Instant.now(); var session = sessions.saveAndFlush(new AuthSession(user.getId(), now.plusSeconds(3600)));
            var claims = JwtClaimsSet.builder().issuer("incident-ops").audience(List.of("incident-ops-api")).subject(user.getId())
                .claim("sid", session.getId()).issuedAt(now).notBefore(now).expiresAt(now.plusSeconds(900)).id(UUID.randomUUID().toString()).build();
            return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        });
    }
}
