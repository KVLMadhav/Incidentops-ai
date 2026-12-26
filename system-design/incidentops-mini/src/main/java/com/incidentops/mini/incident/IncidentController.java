package com.incidentops.mini.incident;

import com.incidentops.mini.incident.IncidentModels.AcknowledgeRequest;
import com.incidentops.mini.incident.IncidentModels.Incident;
import com.incidentops.mini.incident.IncidentModels.IncidentDetail;
import com.incidentops.mini.incident.IncidentModels.ResolveRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/incidents")
public class IncidentController {

    private final IncidentService service;

    public IncidentController(IncidentService service) {
        this.service = service;
    }

    @GetMapping
    public List<Incident> activeQueue() {
        return service.activeQueue();
    }

    @GetMapping("/{id}")
    public IncidentDetail detail(@PathVariable("id") long id) {
        return service.detail(id);
    }

    @PostMapping("/{id}/acknowledge")
    public Incident acknowledge(@PathVariable("id") long id, @Valid @RequestBody AcknowledgeRequest request) {
        return service.acknowledge(id, request.responder().trim());
    }

    @PostMapping("/{id}/resolve")
    public Incident resolve(@PathVariable("id") long id, @Valid @RequestBody ResolveRequest request) {
        return service.resolve(id, request.responder().trim(), request.note().trim());
    }
}
