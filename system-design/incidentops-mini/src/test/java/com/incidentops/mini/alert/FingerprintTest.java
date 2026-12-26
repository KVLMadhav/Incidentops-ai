package com.incidentops.mini.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

class FingerprintTest {

    @Test
    void spellingDifferencesDoNotSplitOneProblem() {
        assertEquals("payment-api:high-error-rate", Fingerprint.of("payment-api", "high-error-rate"));
        assertEquals("payment-api:high-error-rate", Fingerprint.of("  Payment API ", "HIGH_ERROR_RATE"));
    }

    @Test
    void differentProblemsOnOneServiceStaySeparate() {
        assertNotEquals(Fingerprint.of("payment-api", "high-error-rate"), Fingerprint.of("payment-api", "disk-full"));
    }
}
