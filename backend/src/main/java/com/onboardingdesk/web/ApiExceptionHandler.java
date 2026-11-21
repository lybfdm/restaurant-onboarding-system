package com.onboardingdesk.web;

import com.onboardingdesk.crm.CrmException;
import com.onboardingdesk.service.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/** Every error is {"error", "message"} JSON a person can read. Never a stack trace. */
@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> api(ApiException e) {
        if (e.status() >= 500) log.warn("answering {} {}", e.status(), e.code());
        return ResponseEntity.status(e.status()).body(e.body());
    }

    @ExceptionHandler(CrmException.class)
    public ResponseEntity<Map<String, Object>> crm(CrmException e) {
        log.warn("CRM problem: {} ({})", e.getClass().getSimpleName(), e.getMessage());
        String code = e instanceof CrmException.WriteTimeout ? "write_unconfirmed" : "crm_unavailable";
        return ResponseEntity.status(503).body(body(code, "The CRM is unavailable right now. " + e.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadable(HttpMessageNotReadableException e) {
        return ResponseEntity.status(400).body(body("bad_request", "The request body is not valid JSON."));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> other(Exception e) {
        if (e instanceof ErrorResponse er) {
            int status = er.getStatusCode().value();
            String code = status == 404 ? "not_found" : status < 500 ? "bad_request" : "internal_error";
            String message = status == 404 ? "No such endpoint." : status == 405 ? "That method is not allowed here." : "The request is not valid.";
            return ResponseEntity.status(status).body(body(code, message));
        }
        log.error("unexpected error", e);
        return ResponseEntity.status(500).body(body("internal_error", "Something went wrong in Onboarding Desk. Try again; if it keeps happening, check the server log."));
    }

    private static Map<String, Object> body(String code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", code);
        m.put("message", message);
        return m;
    }
}
