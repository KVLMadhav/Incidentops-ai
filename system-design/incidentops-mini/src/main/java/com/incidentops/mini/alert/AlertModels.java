package com.incidentops.mini.alert;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** The shapes of data that enter and leave the alert side of the system. */
public final class AlertModels {

    // No colon allowed: Fingerprint joins the two names with one, and "a:b" + "c"
    // must never look the same as "a" + "b:c".
    private static final String NAME = "[A-Za-z0-9 ._-]+";
    private static final String NAME_MESSAGE = "may only contain letters, digits, spaces, dots, dashes and underscores";

    private AlertModels() {
    }

    public record AlertRequest(
            @NotBlank @Size(max = 60) String source,
            @NotBlank @Size(max = 120) String externalId,
            @NotBlank @Size(max = 80) @Pattern(regexp = NAME, message = NAME_MESSAGE) String service,
            @NotBlank @Size(max = 80) @Pattern(regexp = NAME, message = NAME_MESSAGE) String alertType,
            // 1 is the worst (customers are down), 4 is the mildest.
            @NotNull @Min(1) @Max(4) Integer severity,
            @NotBlank @Size(max = 500) String message) {
    }

    /** An alert after its names have been cleaned up. Everything past the service boundary uses this. */
    public record Alert(String source, String externalId, String service, String alertType,
                        int severity, String message) {
    }

    public record StoredAlert(long id, long incidentId, Alert content) {
    }

    public enum Outcome { OPENED_INCIDENT, JOINED_INCIDENT, DUPLICATE_DELIVERY }

    public record AlertResult(long alertId, long incidentId, Outcome outcome) {
    }
}
