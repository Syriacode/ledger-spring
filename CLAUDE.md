# ledger-spring

A double-entry payments ledger in Java and Spring Boot, with a MongoDB audit log. It's a port of
https://github.com/Syriacode/payments-ledger (Go).

## How to work with me

- I'm new to Spring Boot and my Java is rusty. I know Python well and some Go and C#.
- Explain each change and why. The first time an annotation or Java feature appears, explain it in one or two sentences and
  point to its row in GUIDE.md (S1-S9, J1-J8).
- When I ask for a hint, give one hint only. `LedgerService.transfer()` is mine to type.
- After changing code, run `./mvnw test` and show me the result. The tests need Docker.
- Never edit a test to make it pass.

## Commands

```bash
docker compose up -d --wait     # Postgres on 5435, MongoDB on 27018
./mvnw spring-boot:run          # http://localhost:8080
./mvnw test                     # starts its own databases with Testcontainers
```

## Versions: Java 21, Spring Boot 4.2

Many examples are for Spring Boot 3. In this project:

- Starters: `spring-boot-starter-webmvc` (not `-web`), and `spring-boot-starter-webmvc-test` for tests.
- `AutoConfigureMockMvc` and `WebMvcTest` are in `org.springframework.boot.webmvc.test.autoconfigure`.
- Jackson 3: packages start with `tools.jackson`, use `JsonMapper`, and `JacksonException` is unchecked.
- MongoDB address: `spring.mongodb.uri` (not `spring.data.mongodb.uri`).
- Testcontainers 2: artifacts `testcontainers-postgresql` and `testcontainers-mongodb`; classes
  `org.testcontainers.postgresql.PostgreSQLContainer` and `org.testcontainers.mongodb.MongoDBContainer`, without `<?>`.
- Don't name a bean method `mongo`: Spring Boot already has a bean with that name. Use `mongoContainer`.
- Status 422 is `HttpStatus.UNPROCESSABLE_CONTENT`.
- Don't add version numbers for libraries that Spring Boot manages.

## Rules

- Amounts are `long` cents. Never `double` or `float`.
- Constructor injection, no `@Autowired` on fields (tests may use it).
- `schema.sql` creates the tables; Hibernate only validates.
- Nothing slow or external inside a `@Transactional` method.

## Environment

- Windows with Git Bash. Shell commands are POSIX bash.
