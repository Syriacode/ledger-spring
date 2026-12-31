package com.syriacode.ledger;

import java.time.Instant;
import java.util.Map;

import org.springframework.data.mongodb.core.mapping.Document;

/** One HTTP request and how it ended, stored as one document in the "audit" collection. */
@Document("audit")
public record AuditEvent(
        String id, // null until MongoDB makes one
        Instant at,
        String method,
        String path,
        int status,
        long millis,
        String idempotencyKey,
        Map<String, Object> request) {
}
