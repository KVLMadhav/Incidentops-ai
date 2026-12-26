package com.incidentops.mini.incident;

import com.incidentops.mini.alert.AlertModels.Alert;
import com.incidentops.mini.incident.IncidentModels.Incident;
import com.incidentops.mini.incident.IncidentModels.Status;
import com.incidentops.mini.incident.IncidentModels.TimelineEntry;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class IncidentRepository {

    /** Which incident an alert landed in, and whether it was the one that opened it. */
    public record Placement(long incidentId, boolean opened) {
    }

    private static final RowMapper<Incident> INCIDENT = (rs, rowNum) -> new Incident(
            rs.getLong("id"), rs.getString("service"), rs.getString("alert_type"), rs.getString("title"),
            rs.getInt("severity"), Status.valueOf(rs.getString("status")), rs.getInt("alert_count"),
            rs.getObject("opened_at", OffsetDateTime.class), rs.getObject("last_alert_at", OffsetDateTime.class),
            rs.getString("acknowledged_by"), rs.getString("resolved_by"));

    private final JdbcClient jdbc;

    public IncidentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Opens an incident, or joins the unresolved one for the same problem, in a single statement.
     *
     * Doing this as "SELECT, then INSERT if nothing came back" looks fine and fails in a real storm:
     * fifty requests all see nothing, and fifty incidents appear. Here the unique index decides.
     * The WHERE after the column must match the index's own WHERE, or PostgreSQL will not use it.
     */
    public Placement openOrJoin(String fingerprint, Alert alert) {
        return jdbc.sql("""
                        INSERT INTO incidents (fingerprint, service, alert_type, title, severity)
                        VALUES (:fingerprint, :service, :alertType, :title, :severity)
                        ON CONFLICT (fingerprint) WHERE status <> 'RESOLVED'
                        DO UPDATE SET
                            alert_count   = incidents.alert_count + 1,
                            severity      = LEAST(incidents.severity, EXCLUDED.severity),
                            last_alert_at = GREATEST(incidents.last_alert_at, EXCLUDED.last_alert_at)
                        RETURNING id, alert_count
                        """)
                .param("fingerprint", fingerprint)
                .param("service", alert.service())
                .param("alertType", alert.alertType())
                .param("title", alert.message())
                .param("severity", alert.severity())
                // Joining always adds one, so a count of exactly 1 can only mean we just created the row.
                .query((rs, rowNum) -> new Placement(rs.getLong("id"), rs.getInt("alert_count") == 1))
                .single();
    }

    public Optional<Incident> find(long id) {
        return jdbc.sql("SELECT * FROM incidents WHERE id = :id").param("id", id).query(INCIDENT).optional();
    }

    public List<Incident> activeQueue(int limit) {
        return jdbc.sql("""
                        SELECT * FROM incidents
                        WHERE status <> 'RESOLVED'
                        ORDER BY severity, opened_at
                        LIMIT :limit
                        """)
                .param("limit", limit)
                .query(INCIDENT)
                .list();
    }

    /**
     * The status check lives inside the UPDATE, so checking and changing cannot be split by another
     * request. Two people clicking together get 1 and 0 back, never 1 and 1.
     */
    public boolean acknowledge(long id, String responder) {
        return jdbc.sql("""
                        UPDATE incidents
                        SET status = 'ACKNOWLEDGED', acknowledged_by = :responder, acknowledged_at = now()
                        WHERE id = :id AND status = 'OPEN'
                        """)
                .param("id", id)
                .param("responder", responder)
                .update() == 1;
    }

    public boolean resolve(long id, String responder) {
        return jdbc.sql("""
                        UPDATE incidents
                        SET status = 'RESOLVED', resolved_by = :responder, resolved_at = now()
                        WHERE id = :id AND status = 'ACKNOWLEDGED'
                        """)
                .param("id", id)
                .param("responder", responder)
                .update() == 1;
    }

    public void addEvent(long incidentId, String type, String actor, String note) {
        jdbc.sql("""
                        INSERT INTO incident_events (incident_id, event_type, actor, note)
                        VALUES (:incidentId, :type, :actor, :note)
                        """)
                .param("incidentId", incidentId)
                .param("type", type)
                .param("actor", actor)
                .param("note", note)
                .update();
    }

    public List<TimelineEntry> timeline(long incidentId) {
        return jdbc.sql("SELECT * FROM incident_events WHERE incident_id = :incidentId ORDER BY id")
                .param("incidentId", incidentId)
                .query((rs, rowNum) -> new TimelineEntry(rs.getString("event_type"), rs.getString("actor"),
                        rs.getString("note"), rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }
}
