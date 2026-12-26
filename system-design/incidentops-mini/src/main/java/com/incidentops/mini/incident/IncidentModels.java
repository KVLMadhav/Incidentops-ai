package com.incidentops.mini.incident;

import com.incidentops.mini.alert.AlertModels.StoredAlert;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;

/** The shapes of data that enter and leave the incident side of the system. */
public final class IncidentModels {

    private IncidentModels() {
    }

    public enum Status { OPEN, ACKNOWLEDGED, RESOLVED }

    public record Incident(long id, String service, String alertType, String title, int severity,
                           Status status, int alertCount, OffsetDateTime openedAt, OffsetDateTime lastAlertAt,
                           String acknowledgedBy, String resolvedBy) {
    }

    public record TimelineEntry(String type, String actor, String note, OffsetDateTime at) {
    }

    /** Everything a responder needs on one screen. An AI investigator would start from this same bundle. */
    public record IncidentDetail(Incident incident, List<TimelineEntry> timeline, List<StoredAlert> latestAlerts) {
    }

    public record AcknowledgeRequest(@NotBlank @Size(max = 80) String responder) {
    }

    // The note is mandatory: "what fixed it" is the most useful line the next person on call will read.
    public record ResolveRequest(@NotBlank @Size(max = 80) String responder,
                                 @NotBlank @Size(max = 500) String note) {
    }
}
