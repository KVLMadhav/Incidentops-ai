package com.incidentops.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.incidentops.entity.Role;
import com.incidentops.exception.ApiException;
import com.incidentops.identity.team.TeamService;
import com.incidentops.knowledge.EmbeddingClient;
import com.incidentops.knowledge.HybridRanker;
import com.incidentops.knowledge.KnowledgeService;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * Read-only investigation. It reads incident facts and authorized knowledge, asks the model for structured advice,
 * validates the reply and every citation, and writes ONLY to ai_investigations and ai_investigation_sources.
 * Model output is never executed, and the model has no tools. Prompts and raw replies are never logged.
 */
@Service
public class AiInvestigationService {
    private static final Logger log = LoggerFactory.getLogger(AiInvestigationService.class);
    public static final int TOP_K = 5;

    public record SourceView(String chunkId, String documentId, String documentTitle, int documentVersion, String heading,
                             String excerpt, int rank, double keywordScore, double vectorScore, double score) { }
    public record InvestigationView(String id, String incidentId, String status, String provider, String model, boolean fakeProvider,
                                    String promptVersion, Instant createdAt, String errorCode, Map<String, Object> result, List<SourceView> sources,
                                    Integer inputTokens, Integer outputTokens, Long latencyMs) { }
    /** Usage of the model call behind an investigation; NONE when no call finished. */
    private record Usage(Integer inputTokens, Integer outputTokens, Long latencyMs) { static final Usage NONE = new Usage(null, null, null); }
    public record Status(boolean enabled, String provider, String model, boolean fakeProvider, String embeddingModel, int embeddingDimension,
                         int chunkMaxChars, double hybridKeywordWeight) { }

    private final TeamService teams;
    private final JdbcTemplate jdbc;
    private final KnowledgeService knowledge;
    private final AiModelClient model;
    private final EmbeddingClient embedder;
    private final ObjectMapper json;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final TransactionTemplate tx;
    private final boolean enabled;
    private final int maxAttempts;

    public AiInvestigationService(TeamService teams, JdbcTemplate jdbc, KnowledgeService knowledge, AiModelClient model,
                                  EmbeddingClient embedder, ObjectMapper json, Clock clock, MeterRegistry metrics,
                                  PlatformTransactionManager transactionManager,
                                  @Value("${app.ai.enabled:false}") boolean enabled, @Value("${app.ai.max-attempts:2}") int maxAttempts) {
        this.teams = teams; this.jdbc = jdbc; this.knowledge = knowledge; this.model = model; this.embedder = embedder;
        this.json = json; this.clock = clock; this.metrics = metrics; this.tx = new TransactionTemplate(transactionManager);
        this.enabled = enabled; this.maxAttempts = Math.max(1, Math.min(maxAttempts, 3));
    }

    public Status status(String actor, String team) {
        teams.requireMembership(actor, team);
        return new Status(enabled, model.providerName(), model.modelName(), model.isFake(), embedder.modelName(), embedder.dimension(),
            knowledge.chunkMaxChars(), knowledge.hybridKeywordWeight());
    }

    public InvestigationView investigate(String actor, String team, String incidentId) {
        teams.requireRole(actor, team, Role.ADMIN, Role.INCIDENT_MANAGER, Role.RESPONDER); // VIEWER is rejected with 403
        if (!enabled) {
            metrics.counter("incidentops.ai.investigations", "outcome", "disabled").increment();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_DISABLED", "AI investigation is turned off for this deployment");
        }
        long started = System.nanoTime();
        var incident = jdbc.queryForList("SELECT service_id, incident_number, title, description, severity, status FROM incidents WHERE id=? AND team_id=?", incidentId, team);
        if (incident.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "INCIDENT_NOT_FOUND", "Incident was not found");
        var row = incident.get(0);
        String serviceId = (String) row.get("service_id");
        List<String> alerts = jdbc.queryForList("SELECT a.severity || ' ' || a.source || ': ' || a.title FROM incident_alerts l JOIN alerts a ON a.id=l.alert_id WHERE l.incident_id=? AND l.team_id=? ORDER BY l.linked_at, l.id LIMIT 10", String.class, incidentId, team);
        List<String> notes = jdbc.queryForList("SELECT body FROM incident_notes WHERE incident_id=? AND team_id=? ORDER BY created_at DESC, id LIMIT 10", String.class, incidentId, team);
        List<String> history = jdbc.query("SELECT old_status, new_status, reason FROM incident_status_history WHERE incident_id=? AND team_id=? ORDER BY changed_at, id LIMIT 20",
            (rs, n) -> (rs.getString("old_status") == null ? "-" : rs.getString("old_status")) + " -> " + rs.getString("new_status") + (rs.getString("reason") == null ? "" : " (" + rs.getString("reason") + ")"), incidentId, team);
        List<String> sla = jdbc.query("SELECT target, due_at, completed_at, breached_at FROM incident_sla_targets WHERE incident_id=? ORDER BY target",
            (rs, n) -> rs.getString("target") + " due " + rs.getTimestamp("due_at").toInstant() + (rs.getTimestamp("completed_at") == null ? " not completed" : " completed") + (rs.getTimestamp("breached_at") == null ? "" : " BREACHED"), incidentId);
        Map<String, String> similarMap = new LinkedHashMap<>();
        jdbc.query("SELECT incident_number, title FROM incidents WHERE team_id=? AND service_id=? AND id<>? ORDER BY created_at DESC, id LIMIT 5",
            rs -> { similarMap.put(rs.getString("incident_number"), rs.getString("title")); }, team, serviceId, incidentId);
        List<String> similar = similarMap.entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).toList();
        String serviceName = jdbc.queryForObject("SELECT name FROM monitored_services WHERE id=? AND team_id=?", String.class, serviceId, team);

        String text = (row.get("title") + " " + (row.get("description") == null ? "" : row.get("description")) + " " + String.join(" ", alerts)).strip();
        if (text.length() > KnowledgeService.MAX_QUERY) text = text.substring(0, KnowledgeService.MAX_QUERY);

        List<KnowledgeService.Hit> hits;
        try {
            hits = knowledge.retrieve(team, serviceId, text, HybridRanker.Mode.HYBRID, TOP_K, InvestigationPrompt.MAX_EXCERPT);
        } catch (ApiException e) {
            if ("QUERY_NOT_SEARCHABLE".equals(e.code()) || "INVALID_QUERY".equals(e.code())) hits = List.of();
            else { store(team, incidentId, actor, "FAILED", "RETRIEVAL_FAILED", null, List.of(), Usage.NONE); outcome("retrieval_failed", started); throw e; }
        }
        if (hits.isEmpty()) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("summary", "No authorized knowledge matched this incident, so no analysis was produced.");
            result.put("missingEvidence", List.of("No runbook or knowledge document in this team and service scope matched the incident text."));
            String id = store(team, incidentId, actor, "INSUFFICIENT_EVIDENCE", null, result, List.of(), Usage.NONE);
            outcome("insufficient_evidence", started);
            return load(team, id);
        }

        var facts = new InvestigationPrompt.Facts((String) row.get("incident_number"), (String) row.get("title"), (String) row.get("severity"),
            (String) row.get("status"), serviceName, (String) row.get("description"), alerts, notes, history, sla, similar);
        List<InvestigationPrompt.Source> sources = hits.stream().map(h -> new InvestigationPrompt.Source(h.chunkId(), h.documentTitle(), h.heading(), h.excerpt())).toList();
        String system = InvestigationPrompt.system(), user = InvestigationPrompt.user(facts, sources);

        String raw = null;
        Usage usage = Usage.NONE;
        AiModelClient.AiProviderException failure = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            long asked = System.nanoTime();
            try {
                AiModelClient.Reply reply = model.complete(system, user);
                raw = reply.text(); failure = null;
                usage = new Usage(reply.inputTokens(), reply.outputTokens(), java.time.Duration.ofNanos(System.nanoTime() - asked).toMillis());
                break;
            }
            catch (AiModelClient.AiProviderException e) {
                failure = e;
                metrics.counter("incidentops.ai.provider.errors", "kind", e.kind().name()).increment();
                if (e.kind() != AiModelClient.AiProviderException.Kind.TIMEOUT) break; // only timeouts are safe to retry
            }
        }
        if (failure != null) {
            String code = switch (failure.kind()) {
                case TIMEOUT -> "AI_TIMEOUT"; case RATE_LIMITED -> "AI_RATE_LIMITED"; case NOT_CONFIGURED -> "AI_NOT_CONFIGURED";
                case DISABLED -> "AI_DISABLED"; case UNAVAILABLE -> "AI_PROVIDER_ERROR"; };
            store(team, incidentId, actor, "FAILED", code, null, hits, usage);
            outcome("provider_error", started);
            HttpStatus status = switch (failure.kind()) {
                case TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT; case RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
                case NOT_CONFIGURED, DISABLED -> HttpStatus.SERVICE_UNAVAILABLE; case UNAVAILABLE -> HttpStatus.BAD_GATEWAY; };
            throw new ApiException(status, code, "The AI provider could not complete the investigation");
        }

        Map<String, Object> parsed = null;
        String problem = null;
        try { parsed = json.readValue(stripFence(raw), new TypeReference<Map<String, Object>>() { }); }
        catch (JsonProcessingException | RuntimeException e) { problem = "MALFORMED_OUTPUT"; }
        if (problem == null) {
            Set<String> allowedIds = new HashSet<>();
            hits.forEach(h -> allowedIds.add(h.chunkId()));
            List<String> problems = InvestigationValidator.validate(parsed, allowedIds, similarMap.keySet());
            if (!problems.isEmpty()) problem = problems.stream().anyMatch(p -> p.contains("not retrieved for this request")) ? "CITATION_INVALID" : "MALFORMED_OUTPUT";
        }
        String serialized = null;
        if (problem == null) {
            try { serialized = json.writeValueAsString(parsed); if (serialized.length() > 20000) problem = "MALFORMED_OUTPUT"; }
            catch (JsonProcessingException e) { problem = "MALFORMED_OUTPUT"; }
        }
        if (problem != null) {
            metrics.counter("incidentops.ai.validation.failures", "kind", "CITATION_INVALID".equals(problem) ? "citation" : "schema").increment();
            store(team, incidentId, actor, "FAILED", problem, null, hits, usage);
            outcome("invalid_output", started);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AI_" + problem, "The AI reply failed validation and was discarded");
        }
        boolean refused = InvestigationValidator.isRefusal(parsed);
        String id = store(team, incidentId, actor, refused ? "INSUFFICIENT_EVIDENCE" : "COMPLETED", null, parsed, hits, usage);
        outcome(refused ? "insufficient_evidence" : "completed", started);
        log.info("ai investigation completed incident={} sources={} fake={}", incidentId, hits.size(), model.isFake());
        return load(team, id);
    }

    public List<InvestigationView> list(String actor, String team, String incidentId) {
        teams.requireMembership(actor, team); // VIEWER may read stored results; only running one is restricted
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM incidents WHERE id=? AND team_id=?", Integer.class, incidentId, team);
        if (n == null || n == 0) throw new ApiException(HttpStatus.NOT_FOUND, "INCIDENT_NOT_FOUND", "Incident was not found");
        List<String> ids = jdbc.queryForList("SELECT id FROM ai_investigations WHERE team_id=? AND incident_id=? ORDER BY created_at DESC, id LIMIT 10", String.class, team, incidentId);
        return ids.stream().map(id -> load(team, id)).toList();
    }

    private String store(String team, String incident, String actor, String status, String errorCode, Map<String, Object> result, List<KnowledgeService.Hit> hits, Usage usage) {
        String id = UUID.randomUUID().toString();
        String resultJson = null;
        try { resultJson = result == null ? null : json.writeValueAsString(result); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        final String stored = resultJson;
        Timestamp now = Timestamp.from(clock.instant());
        tx.executeWithoutResult(s -> {
            jdbc.update("INSERT INTO ai_investigations(id,team_id,incident_id,requested_by,status,provider,model,fake_provider,prompt_version,result_json,error_code,retrieved_count,created_at,completed_at,input_tokens,output_tokens,latency_ms) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, team, incident, actor, status, model.providerName(), model.modelName(), model.isFake(), InvestigationPrompt.VERSION, stored, errorCode, hits.size(), now, now,
                usage.inputTokens(), usage.outputTokens(), usage.latencyMs());
            for (int i = 0; i < hits.size(); i++) {
                var h = hits.get(i);
                jdbc.update("INSERT INTO ai_investigation_sources(investigation_id,chunk_id,rank_no,keyword_score,vector_score,hybrid_score,document_version) VALUES (?,?,?,?,?,?,?)",
                    id, h.chunkId(), i + 1, h.keywordScore(), h.vectorScore(), h.score(), h.documentVersion());
            }
        });
        return id;
    }

    @SuppressWarnings("unchecked")
    private InvestigationView load(String team, String id) {
        var rows = jdbc.queryForList("SELECT * FROM ai_investigations WHERE id=? AND team_id=?", id, team);
        if (rows.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "INVESTIGATION_NOT_FOUND", "Investigation was not found");
        var r = rows.get(0);
        Map<String, Object> result = null;
        try { if (r.get("result_json") != null) result = json.readValue((String) r.get("result_json"), new TypeReference<Map<String, Object>>() { }); }
        catch (JsonProcessingException e) { result = null; }
        List<SourceView> sources = jdbc.query("SELECT s.chunk_id, s.rank_no, s.keyword_score, s.vector_score, s.hybrid_score, s.document_version, c.document_id, c.heading, c.content, d.title FROM ai_investigation_sources s JOIN knowledge_chunks c ON c.id=s.chunk_id JOIN knowledge_documents d ON d.id=c.document_id WHERE s.investigation_id=? AND c.team_id=? ORDER BY s.rank_no",
            (rs, n) -> new SourceView(rs.getString("chunk_id"), rs.getString("document_id"), rs.getString("title"), rs.getInt("document_version"),
                rs.getString("heading"), cut(rs.getString("content"), 300), rs.getInt("rank_no"), rs.getDouble("keyword_score"), rs.getDouble("vector_score"), rs.getDouble("hybrid_score")), id, team);
        return new InvestigationView(id, (String) r.get("incident_id"), (String) r.get("status"), (String) r.get("provider"), (String) r.get("model"),
            (Boolean) r.get("fake_provider"), (String) r.get("prompt_version"), ((java.sql.Timestamp) r.get("created_at")).toInstant(),
            (String) r.get("error_code"), result, sources,
            (Integer) r.get("input_tokens"), (Integer) r.get("output_tokens"), (Long) r.get("latency_ms"));
    }

    private void outcome(String outcome, long startedNanos) {
        metrics.counter("incidentops.ai.investigations", "outcome", outcome).increment();
        metrics.timer("incidentops.ai.latency").record(java.time.Duration.ofNanos(System.nanoTime() - startedNanos));
    }

    private static String stripFence(String raw) {
        String t = raw == null ? "" : raw.strip();
        if (t.startsWith("```")) {
            int nl = t.indexOf('\n');
            int end = t.lastIndexOf("```");
            if (nl > 0 && end > nl) t = t.substring(nl + 1, end).strip();
        }
        return t;
    }

    private static String cut(String s, int max) {
        String t = s == null ? "" : s.strip();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }
}
