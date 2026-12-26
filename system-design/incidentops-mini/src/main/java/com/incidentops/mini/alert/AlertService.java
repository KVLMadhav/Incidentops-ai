package com.incidentops.mini.alert;

import com.incidentops.mini.alert.AlertModels.Alert;
import com.incidentops.mini.alert.AlertModels.AlertRequest;
import com.incidentops.mini.alert.AlertModels.AlertResult;
import com.incidentops.mini.alert.AlertModels.Outcome;
import com.incidentops.mini.alert.AlertModels.StoredAlert;
import com.incidentops.mini.incident.IncidentRepository;
import com.incidentops.mini.incident.IncidentRepository.Placement;
import com.incidentops.mini.web.ApiException;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Storm Guard: many alerts about one problem become one incident. */
@Service
public class AlertService {

    private final AlertRepository alerts;
    private final IncidentRepository incidents;

    public AlertService(AlertRepository alerts, IncidentRepository incidents) {
        this.alerts = alerts;
        this.incidents = incidents;
    }

    /**
     * Everything here commits together or not at all. If we crash halfway, the sender gets no
     * success response, retries with the same externalId, and starts from a clean slate.
     */
    @Transactional
    public AlertResult receive(AlertRequest request) {
        Alert alert = clean(request);

        // Check for a retry before touching the incident, otherwise a flaky network
        // would inflate alert_count and make a small problem look like a storm.
        Optional<Long> newAlertId = alerts.insertIfNew(alert);
        if (newAlertId.isEmpty()) {
            return answerRetry(alert);
        }
        long alertId = newAlertId.get();

        String fingerprint = Fingerprint.of(alert.service(), alert.alertType());
        Placement placement = incidents.openOrJoin(fingerprint, alert);
        alerts.attachToIncident(alertId, placement.incidentId());

        if (placement.opened()) {
            incidents.addEvent(placement.incidentId(), "OPENED", "storm-guard", alert.message());
            return new AlertResult(alertId, placement.incidentId(), Outcome.OPENED_INCIDENT);
        }
        return new AlertResult(alertId, placement.incidentId(), Outcome.JOINED_INCIDENT);
    }

    private AlertResult answerRetry(Alert alert) {
        StoredAlert original = alerts.findDelivery(alert.source(), alert.externalId());
        // Same ID, different content is a bug in the sender. Saying "OK" would silently lose an alert.
        if (!original.content().equals(alert)) {
            throw new ApiException(HttpStatus.CONFLICT, "ALERT_ID_REUSED",
                    "externalId '" + alert.externalId() + "' was already used for a different alert");
        }
        return new AlertResult(original.id(), original.incidentId(), Outcome.DUPLICATE_DELIVERY);
    }

    private static Alert clean(AlertRequest r) {
        return new Alert(r.source().trim(), r.externalId().trim(), Fingerprint.normalize(r.service()),
                Fingerprint.normalize(r.alertType()), r.severity(), r.message().trim());
    }
}
