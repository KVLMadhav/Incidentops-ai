package com.incidentops.mini.alert;

import com.incidentops.mini.alert.AlertModels.AlertRequest;
import com.incidentops.mini.alert.AlertModels.AlertResult;
import com.incidentops.mini.alert.AlertModels.Outcome;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/alerts")
public class AlertController {

    private final AlertService service;

    public AlertController(AlertService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<AlertResult> receive(@Valid @RequestBody AlertRequest request) {
        AlertResult result = service.receive(request);
        // A retry is still a success for the sender; it just did not create anything new.
        HttpStatus status = result.outcome() == Outcome.DUPLICATE_DELIVERY ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(result);
    }
}
