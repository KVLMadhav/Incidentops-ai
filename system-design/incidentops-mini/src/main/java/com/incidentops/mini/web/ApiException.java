package com.incidentops.mini.web;

import org.springframework.http.HttpStatus;

/** A business rule said no. Carries the HTTP status and a code that client programs can check. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
