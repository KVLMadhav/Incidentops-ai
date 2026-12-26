package com.incidentops.mini.alert;

import com.incidentops.mini.alert.AlertModels.Alert;
import com.incidentops.mini.alert.AlertModels.StoredAlert;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AlertRepository {

    private static final RowMapper<StoredAlert> STORED_ALERT = (rs, rowNum) -> new StoredAlert(
            rs.getLong("id"),
            rs.getLong("incident_id"),
            new Alert(rs.getString("source"), rs.getString("external_id"), rs.getString("service"),
                    rs.getString("alert_type"), rs.getInt("severity"), rs.getString("message")));

    private final JdbcClient jdbc;

    public AlertRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Empty means this delivery is already stored. If an identical request is in flight right now,
     * PostgreSQL makes us wait here until it commits or rolls back, so we never guess.
     */
    public Optional<Long> insertIfNew(Alert alert) {
        return jdbc.sql("""
                        INSERT INTO alerts (source, external_id, service, alert_type, severity, message)
                        VALUES (:source, :externalId, :service, :alertType, :severity, :message)
                        ON CONFLICT (source, external_id) DO NOTHING
                        RETURNING id
                        """)
                .param("source", alert.source())
                .param("externalId", alert.externalId())
                .param("service", alert.service())
                .param("alertType", alert.alertType())
                .param("severity", alert.severity())
                .param("message", alert.message())
                .query(Long.class)
                .optional();
    }

    public void attachToIncident(long alertId, long incidentId) {
        jdbc.sql("UPDATE alerts SET incident_id = :incidentId WHERE id = :alertId")
                .param("incidentId", incidentId)
                .param("alertId", alertId)
                .update();
    }

    public StoredAlert findDelivery(String source, String externalId) {
        return jdbc.sql("SELECT * FROM alerts WHERE source = :source AND external_id = :externalId")
                .param("source", source)
                .param("externalId", externalId)
                .query(STORED_ALERT)
                .single();
    }

    /** Capped, because an incident can own thousands of alerts and nobody reads past the first few. */
    public List<StoredAlert> latestFor(long incidentId, int limit) {
        return jdbc.sql("SELECT * FROM alerts WHERE incident_id = :incidentId ORDER BY id DESC LIMIT :limit")
                .param("incidentId", incidentId)
                .param("limit", limit)
                .query(STORED_ALERT)
                .list();
    }
}
