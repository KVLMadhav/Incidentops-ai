package com.incidentops.mini.alert;

import java.util.Locale;

/**
 * Decides whether two alerts are about the same problem.
 *
 * Severity and message are left out deliberately. "Error rate 12%" and "Error rate 31%" are the
 * same outage getting worse, and paging someone twice for it is exactly what we want to avoid.
 */
public final class Fingerprint {

    private Fingerprint() {
    }

    public static String of(String service, String alertType) {
        return normalize(service) + ":" + normalize(alertType);
    }

    /** Different tools write "Payment API" and "payment-api"; both should land in one incident. */
    public static String normalize(String name) {
        return name.trim().toLowerCase(Locale.ROOT).replaceAll("[ _]+", "-");
    }
}
