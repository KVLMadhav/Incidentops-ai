package com.incidentops.knowledge;

import com.incidentops.entity.Role;
import com.incidentops.exception.ApiException;
import com.incidentops.identity.team.TeamService;
import com.incidentops.incident.IncidentDtos.PageResponse;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * Team-scoped knowledge ingestion and retrieval. Every query filters on team_id (and service scope) inside SQL, so another
 * team's chunks are never read, ranked or returned. PostgreSQL with pgvector is required for search; ingestion writes embeddings.
 */
@Service
public class KnowledgeService {
    public static final int MAX_CONTENT = 200_000, DEFAULT_CHUNK_MAX = 800, DEFAULT_CHUNK_OVERLAP = 100, MAX_QUERY = 300, MAX_RESULTS = 20, EXCERPT = 300;
    public enum SourceType { RUNBOOK_MARKDOWN, TEXT, INCIDENT_SUMMARY }

    public record IngestRequest(@NotBlank @Size(max = 200) String title, @NotNull SourceType sourceType,
                                @Size(max = 36) String serviceId, @NotBlank @Size(max = MAX_CONTENT) String content) { }
    public record DocumentView(String id, String title, String sourceType, String serviceId, int version, String status,
                               int chunkCount, String embeddingModel, Instant createdAt, boolean unchanged) { }
    public record ChunkView(String id, int index, String heading, int start, int end, boolean active, String excerpt) { }
    public record DocumentDetail(DocumentView document, List<ChunkView> chunks) { }
    public record Hit(String chunkId, String documentId, String documentTitle, int documentVersion, String heading, String excerpt,
                      String serviceId, double keywordScore, double vectorScore, double score) { }
    public record SearchResponse(String mode, int count, List<Hit> hits) { }

    private final TeamService teams;
    private final JdbcTemplate jdbc;
    private final EmbeddingClient embedder;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final TransactionTemplate tx;
    private final int chunkMax, chunkOverlap;
    private final double keywordWeight;
    /** Column that holds the current embedder's vectors. Only these two fixed names ever reach the SQL text. */
    private final String vectorColumn;
    private final boolean modelTracked;

    public KnowledgeService(TeamService teams, JdbcTemplate jdbc, EmbeddingClient embedder, Clock clock, MeterRegistry metrics,
                            PlatformTransactionManager transactionManager,
                            @Value("${app.knowledge.chunk-max-chars:800}") int chunkMax,
                            @Value("${app.knowledge.chunk-overlap-chars:100}") int chunkOverlap,
                            @Value("${app.knowledge.hybrid-keyword-weight:0.4}") double keywordWeight) {
        this.teams = teams; this.jdbc = jdbc; this.embedder = embedder; this.clock = clock; this.metrics = metrics;
        this.tx = new TransactionTemplate(transactionManager);
        if (chunkMax < 200 || chunkMax > 2000 || chunkOverlap < 0 || chunkOverlap >= chunkMax / 2) throw new IllegalStateException("app.knowledge chunk settings are out of range");
        if (!(keywordWeight >= 0 && keywordWeight <= 1)) throw new IllegalStateException("app.knowledge.hybrid-keyword-weight must be between 0 and 1");
        this.chunkMax = chunkMax; this.chunkOverlap = chunkOverlap; this.keywordWeight = keywordWeight;
        this.vectorColumn = switch (embedder.dimension()) {
            case 64 -> "embedding";
            case 768 -> "embedding_768";
            default -> throw new IllegalStateException("No vector column exists for " + embedder.dimension() + " dimensions; add a migration first");
        };
        this.modelTracked = embedder.dimension() == 768;
    }

    public int chunkMaxChars() { return chunkMax; }
    public double hybridKeywordWeight() { return keywordWeight; }

    /**
     * Embedding can be a slow network call, so it runs BEFORE the transaction opens: no database connection is held while waiting.
     * The active version is read again inside the transaction, and the one-active-title index stops two parallel writers.
     */
    public DocumentView ingest(String actor, String team, IngestRequest request) {
        teams.requireRole(actor, team, Role.ADMIN, Role.INCIDENT_MANAGER);
        String title = request.title().strip();
        if (title.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TITLE", "Title must not be blank");
        if (request.content().indexOf('\u0000') >= 0) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CONTENT", "Content contains unsupported characters");
        String content = request.content().replace("\r\n", "\n").replace('\r', '\n');
        if (content.isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CONTENT", "Content must not be blank");
        String service = request.serviceId() == null || request.serviceId().isBlank() ? null : request.serviceId();
        if (service != null) requireService(team, service);
        // The chunk settings are part of the identity only when they differ from the defaults, so existing hashes stay valid.
        String chunking = chunkMax == DEFAULT_CHUNK_MAX && chunkOverlap == DEFAULT_CHUNK_OVERLAP ? "" : "\nchunks=" + chunkMax + "/" + chunkOverlap;
        String hash = sha256(service + "\n" + request.sourceType() + "\n" + content + chunking);

        var before = active(team, title);
        if (!before.isEmpty() && hash.equals(before.get(0).get("content_hash"))) return unchanged(team, before.get(0));

        List<TextChunker.Chunk> chunks = new ArrayList<>();
        List<float[]> vectors = new ArrayList<>();
        try {
            for (TextChunker.Chunk c : TextChunker.split(content, chunkMax, chunkOverlap))
                if (c.text().matches("(?s).*[\\p{L}\\p{N}].*")) chunks.add(c);
            for (float[] v : embedder.embedAll(chunks.stream().map(TextChunker.Chunk::text).toList()))
                vectors.add(EmbeddingClient.requireDimension(v, embedder.dimension()));
        } catch (EmbeddingClient.EmbeddingException e) {
            metrics.counter("incidentops.knowledge.ingest", "outcome", "embedding_failed").increment();
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "EMBEDDING_FAILED", "The text could not be embedded");
        } catch (EmbeddingClient.EmbeddingUnavailableException e) { throw embeddingDown(e); }
        if (chunks.isEmpty()) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "NO_EMBEDDABLE_CONTENT", "The text has no searchable words");

        return Objects.requireNonNull(tx.execute(status -> write(actor, team, request.sourceType(), title, service, content, hash, chunks, vectors)));
    }

    private DocumentView write(String actor, String team, SourceType type, String title, String service, String content, String hash,
                               List<TextChunker.Chunk> chunks, List<float[]> vectors) {
        Timestamp now = Timestamp.from(clock.instant());
        int version = 1;
        var existing = active(team, title);
        if (!existing.isEmpty()) {
            var row = existing.get(0);
            if (hash.equals(row.get("content_hash"))) return unchanged(team, row);
            version = ((Number) row.get("version")).intValue() + 1;
            jdbc.update("UPDATE knowledge_documents SET status='SUPERSEDED' WHERE id=? AND team_id=?", row.get("id"), team);
            jdbc.update("UPDATE knowledge_chunks SET active=FALSE WHERE document_id=? AND team_id=?", row.get("id"), team);
        }
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO knowledge_documents(id,team_id,service_id,title,source_type,content_hash,version,status,content,chunk_count,embedding_model,created_by,created_at) VALUES (?,?,?,?,?,?,?,'ACTIVE',?,?,?,?,?)",
            id, team, service, title, type.name(), hash, version, content, chunks.size(), embedder.modelName(), actor, now);
        for (int i = 0; i < chunks.size(); i++) {
            TextChunker.Chunk c = chunks.get(i);
            String chunkId = UUID.randomUUID().toString();
            jdbc.update("INSERT INTO knowledge_chunks(id,document_id,team_id,service_id,chunk_index,heading,start_offset,end_offset,content,active,created_at) VALUES (?,?,?,?,?,?,?,?,?,TRUE,?)",
                chunkId, id, team, service, i, cut(c.heading(), 200), c.start(), c.end(), c.text(), now);
            saveVector(chunkId, vectors.get(i));
        }
        if (type == SourceType.RUNBOOK_MARKDOWN) {
            int updated = jdbc.update("UPDATE runbooks SET service_id=?, current_document_id=?, updated_at=? WHERE team_id=? AND title=?", service, id, now, team, title);
            if (updated == 0) jdbc.update("INSERT INTO runbooks(id,team_id,service_id,title,current_document_id,updated_at) VALUES (?,?,?,?,?,?)",
                UUID.randomUUID().toString(), team, service, title, id, now);
        }
        metrics.counter("incidentops.knowledge.ingest", "outcome", "created").increment();
        return document(team, id, false);
    }

    private List<Map<String, Object>> active(String team, String title) {
        return jdbc.queryForList("SELECT id, version, content_hash FROM knowledge_documents WHERE team_id=? AND title=? AND status='ACTIVE'", team, title);
    }

    private DocumentView unchanged(String team, Map<String, Object> row) {
        metrics.counter("incidentops.knowledge.ingest", "outcome", "unchanged").increment();
        return document(team, (String) row.get("id"), true);
    }

    private void saveVector(String chunkId, float[] vector) {
        String literal = EmbeddingClient.toLiteral(vector);
        if (modelTracked) jdbc.update("UPDATE knowledge_chunks SET embedding_768=?::vector, embedding_768_model=? WHERE id=?", literal, embedder.modelName(), chunkId);
        else jdbc.update("UPDATE knowledge_chunks SET embedding=?::vector WHERE id=?", literal, chunkId);
    }

    /**
     * Gives every active chunk of every team a vector from the current embedder. Chunks that already have one are skipped, so it can be
     * repeated after a failure. Until it finishes, vector search sees only the chunks done so far; keyword search is unaffected.
     */
    public int reembedActiveChunks() {
        String missing = modelTracked ? "(embedding_768 IS NULL OR embedding_768_model IS DISTINCT FROM ?)" : "embedding IS NULL";
        Object[] args = modelTracked ? new Object[] { embedder.modelName() } : new Object[0];
        int updated = 0;
        while (true) {
            var rows = jdbc.queryForList("SELECT id, content FROM knowledge_chunks WHERE active AND " + missing + " ORDER BY id LIMIT 32", args);
            if (rows.isEmpty()) break;
            List<float[]> vectors = embedder.embedAll(rows.stream().map(r -> (String) r.get("content")).toList());
            tx.executeWithoutResult(status -> { for (int i = 0; i < rows.size(); i++) saveVector((String) rows.get(i).get("id"), vectors.get(i)); });
            updated += rows.size();
        }
        jdbc.update("UPDATE knowledge_documents SET embedding_model=? WHERE status='ACTIVE' AND embedding_model<>?", embedder.modelName(), embedder.modelName());
        return updated;
    }

    private ApiException embeddingDown(EmbeddingClient.EmbeddingUnavailableException e) {
        metrics.counter("incidentops.knowledge.embedding.unavailable").increment();
        org.slf4j.LoggerFactory.getLogger(getClass()).atWarn().addKeyValue("model", embedder.modelName())
            .addKeyValue("errorType", (e.getCause() == null ? e : e.getCause()).getClass().getSimpleName()).log("Embedding server unavailable");
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "EMBEDDING_UNAVAILABLE", "The embedding server is not available. Keyword search still works");
    }

    public PageResponse<DocumentView> list(String actor, String team, boolean includeSuperseded, int page, int size) {
        teams.requireMembership(actor, team);
        String where = includeSuperseded ? "team_id=?" : "team_id=? AND status='ACTIVE'";
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_documents WHERE " + where, Long.class, team);
        var items = jdbc.query("SELECT * FROM knowledge_documents WHERE " + where + " ORDER BY created_at DESC, id LIMIT ? OFFSET ?",
            (rs, n) -> view(rs, false), team, size, (long) page * size);
        return new PageResponse<>(items, page, size, total, (int) Math.ceil(total / (double) size));
    }

    public DocumentDetail detail(String actor, String team, String documentId) {
        teams.requireMembership(actor, team);
        DocumentView doc = document(team, documentId, false);
        var chunks = jdbc.query("SELECT id,chunk_index,heading,start_offset,end_offset,active,content FROM knowledge_chunks WHERE document_id=? AND team_id=? ORDER BY chunk_index LIMIT 200",
            (rs, n) -> new ChunkView(rs.getString("id"), rs.getInt("chunk_index"), rs.getString("heading"), rs.getInt("start_offset"),
                rs.getInt("end_offset"), rs.getBoolean("active"), cut(rs.getString("content"), EXCERPT)), documentId, team);
        return new DocumentDetail(doc, chunks);
    }

    public SearchResponse search(String actor, String team, String query, HybridRanker.Mode mode, String serviceId, int limit) {
        teams.requireMembership(actor, team);
        if (serviceId != null && !serviceId.isBlank()) requireService(team, serviceId);
        List<Hit> hits = retrieve(team, serviceId == null || serviceId.isBlank() ? null : serviceId, query, mode, limit, EXCERPT);
        return new SearchResponse(mode.name(), hits.size(), hits);
    }

    /** Authorization boundary: team and optional service scope are part of every SQL statement below. */
    public List<Hit> retrieve(String team, String serviceScope, String query, HybridRanker.Mode mode, int limit, int excerptChars) {
        String q = query == null ? "" : query.strip();
        if (q.isEmpty() || q.length() > MAX_QUERY) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_QUERY", "Query must be 1 to " + MAX_QUERY + " characters");
        int bounded = Math.max(1, Math.min(limit, MAX_RESULTS));
        int fetch = Math.min(bounded * 4, 80);
        List<HybridRanker.Scored> keyword = List.of(), vector = List.of();
        float[] queryVector = null;
        if (mode != HybridRanker.Mode.KEYWORD) {
            try { queryVector = EmbeddingClient.requireDimension(embedder.embedQuery(q), embedder.dimension()); }
            catch (EmbeddingClient.EmbeddingException e) { throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "QUERY_NOT_SEARCHABLE", "The query has no searchable words"); }
            catch (EmbeddingClient.EmbeddingUnavailableException e) { throw embeddingDown(e); }
        }
        try {
            if (mode != HybridRanker.Mode.VECTOR) keyword = keywordCandidates(team, serviceScope, q, fetch);
            if (mode != HybridRanker.Mode.KEYWORD) vector = vectorCandidates(team, serviceScope, queryVector, fetch);
        } catch (DataAccessException e) {
            metrics.counter("incidentops.knowledge.searches", "mode", mode.name(), "outcome", "error").increment();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SEARCH_UNAVAILABLE", "Search is temporarily unavailable");
        }
        List<HybridRanker.Ranked> ranked = HybridRanker.rank(mode, keyword, vector, bounded, keywordWeight);
        List<Hit> hits = hydrate(team, ranked, excerptChars);
        metrics.counter("incidentops.knowledge.searches", "mode", mode.name(), "outcome", "ok").increment();
        metrics.summary("incidentops.knowledge.results").record(hits.size());
        return hits;
    }

    private List<HybridRanker.Scored> keywordCandidates(String team, String service, String q, int fetch) {
        // websearch_to_tsquery requires every word by default. Match any word instead and let ts_rank_cd order the results.
        String anyWord = Arrays.stream(q.split("[^\\p{L}\\p{N}]+")).filter(w -> !w.isEmpty() && !w.equalsIgnoreCase("or"))
            .collect(java.util.stream.Collectors.joining(" or "));
        List<Object> args = new ArrayList<>(List.of(anyWord, team));
        String scope = "";
        if (service != null) { scope = " AND (c.service_id IS NULL OR c.service_id=?)"; args.add(service); }
        args.add(fetch);
        return jdbc.query("SELECT c.id, ts_rank_cd(c.search_vector, tsq) AS score FROM knowledge_chunks c JOIN knowledge_documents d ON d.id=c.document_id AND d.status='ACTIVE', websearch_to_tsquery('english', ?) tsq WHERE c.team_id=? AND c.active AND c.search_vector @@ tsq" + scope + " ORDER BY score DESC, c.id LIMIT ?",
            (rs, n) -> new HybridRanker.Scored(rs.getString("id"), rs.getDouble("score")), args.toArray());
    }

    private List<HybridRanker.Scored> vectorCandidates(String team, String service, float[] queryVector, int fetch) {
        String literal = EmbeddingClient.toLiteral(queryVector);
        List<Object> args = new ArrayList<>(List.of(literal, team));
        String scope = "";
        if (modelTracked) { scope += " AND c.embedding_768_model=?"; args.add(embedder.modelName()); }
        if (service != null) { scope += " AND (c.service_id IS NULL OR c.service_id=?)"; args.add(service); }
        args.add(literal); args.add(fetch);
        return jdbc.query("SELECT c.id, 1 - (c." + vectorColumn + " <=> ?::vector) AS score FROM knowledge_chunks c JOIN knowledge_documents d ON d.id=c.document_id AND d.status='ACTIVE' WHERE c.team_id=? AND c.active AND c." + vectorColumn + " IS NOT NULL" + scope + " ORDER BY c." + vectorColumn + " <=> ?::vector, c.id LIMIT ?",
            (rs, n) -> new HybridRanker.Scored(rs.getString("id"), rs.getDouble("score")), args.toArray());
    }

    private List<Hit> hydrate(String team, List<HybridRanker.Ranked> ranked, int excerptChars) {
        if (ranked.isEmpty()) return List.of();
        String marks = String.join(",", Collections.nCopies(ranked.size(), "?"));
        List<Object> args = new ArrayList<>(List.of(team));
        ranked.forEach(r -> args.add(r.id()));
        Map<String, Map<String, Object>> rows = new HashMap<>();
        for (var row : jdbc.queryForList("SELECT c.id, c.document_id, c.heading, c.content, c.service_id, d.title, d.version FROM knowledge_chunks c JOIN knowledge_documents d ON d.id=c.document_id WHERE c.team_id=? AND c.active AND d.status='ACTIVE' AND c.id IN (" + marks + ")", args.toArray()))
            rows.put((String) row.get("id"), row);
        List<Hit> hits = new ArrayList<>();
        for (HybridRanker.Ranked r : ranked) {
            var row = rows.get(r.id());
            if (row == null) continue; // defensive: dropped if it is not an active chunk of this team
            hits.add(new Hit(r.id(), (String) row.get("document_id"), (String) row.get("title"), ((Number) row.get("version")).intValue(),
                (String) row.get("heading"), cut((String) row.get("content"), excerptChars), (String) row.get("service_id"),
                r.keywordRaw(), r.vectorRaw(), r.hybrid()));
        }
        return hits;
    }

    private DocumentView document(String team, String id, boolean unchanged) {
        var list = jdbc.query("SELECT * FROM knowledge_documents WHERE id=? AND team_id=?", (rs, n) -> view(rs, unchanged), id, team);
        if (list.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "DOCUMENT_NOT_FOUND", "Document was not found");
        return list.get(0);
    }

    private static DocumentView view(java.sql.ResultSet rs, boolean unchanged) throws java.sql.SQLException {
        return new DocumentView(rs.getString("id"), rs.getString("title"), rs.getString("source_type"), rs.getString("service_id"),
            rs.getInt("version"), rs.getString("status"), rs.getInt("chunk_count"), rs.getString("embedding_model"),
            rs.getTimestamp("created_at").toInstant(), unchanged);
    }

    private void requireService(String team, String service) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM monitored_services WHERE id=? AND team_id=?", Integer.class, service, team);
        if (n == null || n == 0) throw new ApiException(HttpStatus.NOT_FOUND, "SERVICE_NOT_FOUND", "Monitored service was not found");
    }

    private static String cut(String s, int max) {
        if (s == null) return "";
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    private static String sha256(String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
