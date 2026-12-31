package com.syriacode.ledger;

import java.util.List;

import org.springframework.data.mongodb.repository.MongoRepository;

public interface AuditRepository extends MongoRepository<AuditEvent, String> {

    List<AuditEvent> findByIdempotencyKeyOrderByAt(String idempotencyKey);
}
