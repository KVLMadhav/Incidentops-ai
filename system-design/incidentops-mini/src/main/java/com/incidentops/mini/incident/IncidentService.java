package com.incidentops.mini.incident;

import com.incidentops.mini.alert.AlertRepository;
import com.incidentops.mini.incident.IncidentModels.Incident;
import com.incidentops.mini.incident.IncidentModels.IncidentDetail;
import com.incidentops.mini.incident.IncidentModels.Status;
import com.incidentops.mini.web.ApiException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The human side: seeing the queue, taking ownership, closing the problem. */
@Service
public class IncidentService {

    private static final int QUEUE_LIMIT = 50;
    private static final int LATEST_ALERTS = 10;

    private final IncidentRepository incidents;
    private final AlertRepository alerts;

    public IncidentService(IncidentRepository incidents, AlertRepository alerts) {
        this.incidents = incidents;
        this.alerts = alerts;
    }

    public List<Incident> activeQueue() {
        return incidents.activeQueue(QUEUE_LIMIT);
    }

    @Transactional(readOnly = true)
    public IncidentDetail detail(long id) {
        return new IncidentDetail(get(id), incidents.timeline(id), alerts.latestFor(id, LATEST_ALERTS));
    }

    @Transactional
    public Incident acknowledge(long id, String responder) {
        boolean changed = incidents.acknowledge(id, responder);
        Incident incident = get(id);
        if (changed) {
            incidents.addEvent(id, "ACKNOWLEDGED", responder, "Took ownership");
            return incident;
        }
        if (incident.status() == Status.RESOLVED) {
            throw conflict("INCIDENT_RESOLVED", "Incident " + id + " is already resolved");
        }
        // The same person tapping twice on a slow phone is not an error.
        if (incident.acknowledgedBy().equals(responder)) {
            return incident;
        }
        throw conflict("ALREADY_ACKNOWLEDGED", "Incident " + id + " is already owned by " + incident.acknowledgedBy());
    }

    /** Anyone may resolve, not only the owner, because shifts change in the middle of an incident. */
    @Transactional
    public Incident resolve(long id, String responder, String note) {
        boolean changed = incidents.resolve(id, responder);
        Incident incident = get(id);
        if (changed) {
            incidents.addEvent(id, "RESOLVED", responder, note);
            return incident;
        }
        if (incident.status() == Status.OPEN) {
            throw conflict("ACKNOWLEDGE_FIRST", "Someone must own incident " + id + " before it can be resolved");
        }
        if (incident.resolvedBy().equals(responder)) {
            return incident;
        }
        throw conflict("INCIDENT_RESOLVED", "Incident " + id + " was already resolved by " + incident.resolvedBy());
    }

    private Incident get(long id) {
        return incidents.find(id).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "INCIDENT_NOT_FOUND", "There is no incident " + id));
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }
}
