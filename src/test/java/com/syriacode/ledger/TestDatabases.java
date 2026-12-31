package com.syriacode.ledger;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** A throwaway Postgres and MongoDB in Docker for the tests. */
@TestConfiguration(proxyBeanMethods = false)
class TestDatabases {

    @Bean
    @ServiceConnection // use this container instead of the address in application.properties
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer("postgres:17");
    }

    @Bean
    @ServiceConnection
    MongoDBContainer mongoContainer() { // not "mongo": Spring Boot already has a bean with that name
        return new MongoDBContainer("mongo:8");
    }
}
