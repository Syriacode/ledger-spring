package com.syriacode.ledger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wraps every request and writes one audit event after it, outside any database transaction.
 * Fails open: if MongoDB can't store the event, the reply goes out unchanged.
 */
@Component
public class AuditFilter extends OncePerRequestFilter {

    private static final int MAX_BODY_BYTES = 10_000;

    private static final Logger log = LoggerFactory.getLogger(AuditFilter.class);

    private final AuditRepository events;
    private final JsonMapper json;

    public AuditFilter(AuditRepository events, JsonMapper json) {
        this.events = events;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // A body can be read only once, so keep a copy of what the app reads.
        var copy = new ContentCachingRequestWrapper(request, MAX_BODY_BYTES);
        Instant start = Instant.now();
        try {
            chain.doFilter(copy, response); // the controller and everything else happens in here
        } finally {
            record(copy, response.getStatus(), start); // always, also after errors
        }
    }

    private void record(ContentCachingRequestWrapper request, int status, Instant start) {
        long millis = Duration.between(start, Instant.now()).toMillis();
        byte[] body = request.getContentAsByteArray();
        try {
            try {
                save(request, status, start, millis, asDocument(body));
            } catch (DataAccessResourceFailureException e) {
                throw e; // MongoDB can't be reached: trying again would only wait again
            } catch (RuntimeException e) {
                // MongoDB, or the mapping to it, refused this body (a field name with a dot, say).
                // Store it as text, so a client can't choose a body that leaves no trace.
                log.warn("audit body stored as text: {}", e.getMessage());
                save(request, status, start, millis, unreadable(body));
            }
        } catch (RuntimeException e) {
            log.error("audit event lost: {} {} {}", request.getMethod(), request.getRequestURI(), status, e);
        }
    }

    private void save(HttpServletRequest request, int status, Instant at, long millis, Map<String, Object> body) {
        events.save(new AuditEvent(null, at, request.getMethod(), request.getRequestURI(), status, millis,
                request.getHeader("Idempotency-Key"), body));
    }

    /** A JSON object as it is, any other text under "unreadable", and null when there is no body. */
    private Map<String, Object> asDocument(byte[] body) {
        if (body.length == 0) {
            return null;
        }
        try {
            Map<String, Object> object = json.readValue(body, new TypeReference<Map<String, Object>>() {
            });
            return object != null ? object : unreadable(body); // the text "null" parses to null
        } catch (JacksonException e) {
            return unreadable(body);
        }
    }

    private static Map<String, Object> unreadable(byte[] body) {
        return body.length == 0 ? null : Map.of("unreadable", new String(body, StandardCharsets.UTF_8));
    }
}
