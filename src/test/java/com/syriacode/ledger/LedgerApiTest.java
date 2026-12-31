package com.syriacode.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The API from the outside. All tests share one database, so each uses its own account names. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestDatabases.class)
class LedgerApiTest {

    @Autowired
    MockMvc http;

    @Autowired
    LedgerService ledger;

    @Autowired
    JdbcTemplate sql;

    @Autowired
    AuditRepository audit;

    private ResultActions createAccount(String json) throws Exception {
        return http.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void createsAnAccount() throws Exception {
        createAccount("{\"name\": \"alice\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.name").value("alice"));
    }

    @Test
    void refusesAnEmptyOrMissingName() throws Exception {
        for (String json : new String[] {"{\"name\": \"  \"}", "{}"}) {
            createAccount(json)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("name is required"));
        }
    }

    @Test
    void refusesATakenName() throws Exception {
        createAccount("{\"name\": \"bob\"}").andExpect(status().isCreated());

        createAccount("{\"name\": \"bob\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("an account with that name already exists"));
    }

    @Test
    void aNewAccountHasBalanceZero() throws Exception {
        long id = ledger.createAccount("carol").getId();

        http.perform(get("/accounts/{id}/balance", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.account").value(id))
                .andExpect(jsonPath("$.balance").value(0));
    }

    @Test
    void aBalanceIsTheSumOfTheAccountsEntries() {
        long dave = ledger.createAccount("dave").getId();
        long erin = ledger.createAccount("erin").getId();
        long transfer = sql.queryForObject(
                "insert into transfers (idempotency_key, from_account, to_account, amount) "
                        + "values ('sum-test', ?, ?, 2500) returning id",
                Long.class, dave, erin);
        String insert = "insert into entries (transfer_id, account_id, amount) values (?, ?, ?)";
        sql.update(insert, transfer, dave, -2500);
        sql.update(insert, transfer, erin, 2500);

        assertThat(ledger.balance(dave)).isEqualTo(-2500);
        assertThat(ledger.balance(erin)).isEqualTo(2500);
    }

    @Test
    void anUnknownAccountIsNotFound() throws Exception {
        http.perform(get("/accounts/999999/balance"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("account not found"));
    }

    @Test
    void invalidJsonIsABadRequest() throws Exception {
        createAccount("{not json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid JSON"));
    }

    @Test
    void anIdThatIsNotANumberIsABadRequest() throws Exception {
        http.perform(get("/accounts/abc/balance"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("id must be a number"));
    }

    @Test
    void springsOwnErrorsHaveTheSameShape() throws Exception {
        http.perform(post("/accounts").content("{\"name\": \"frank\"}"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error").value("unsupported media type"));

        http.perform(get("/nowhere"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("not found"));
    }

    private long externalId() {
        return sql.queryForObject("select id from accounts where name = 'external'", Long.class);
    }

    private ResultActions pay(String key, long from, long to, String amount) throws Exception {
        return http.perform(post("/transfers")
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"from\": " + from + ", \"to\": " + to + ", \"amount\": " + amount + "}"));
    }

    @Test
    void aTransferIs201AndItsRetryIs200() throws Exception {
        long grace = ledger.createAccount("grace").getId();

        pay("api-retry", externalId(), grace, "2500")
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.to").value(grace))
                .andExpect(jsonPath("$.amount").value(2500))
                .andExpect(jsonPath("$.replayed").value(false));

        pay("api-retry", externalId(), grace, "2500")
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.replayed").value(true));

        assertThat(ledger.balance(grace)).isEqualTo(2500);
    }

    @Test
    void anOverdraftIsAConflict() throws Exception {
        long heidi = ledger.createAccount("heidi").getId();
        long ivan = ledger.createAccount("ivan").getId();

        pay("api-overdraft", heidi, ivan, "1")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("insufficient funds"));
    }

    @Test
    void aReusedKeyIsUnprocessable() throws Exception {
        long judy = ledger.createAccount("judy").getId();
        pay("api-reused", externalId(), judy, "2500").andExpect(status().isCreated());

        pay("api-reused", externalId(), judy, "9000")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("idempotency key was already used for a different request"));
    }

    @Test
    void aFractionOfACentIsABadRequest() throws Exception {
        long mallory = ledger.createAccount("mallory").getId();

        pay("api-fraction", externalId(), mallory, "25.9")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid JSON"));

        assertThat(ledger.balance(mallory)).isZero();
    }

    @Test
    void everyRequestIsAuditedAlsoTheRefusedOne() throws Exception {
        long niaj = ledger.createAccount("niaj").getId();

        pay("audit-three", externalId(), niaj, "2500").andExpect(status().isCreated());
        pay("audit-three", externalId(), niaj, "2500").andExpect(status().isOk());
        pay("audit-three", externalId(), niaj, "9000").andExpect(status().isUnprocessableContent());

        List<AuditEvent> events = audit.findByIdempotencyKeyOrderByAt("audit-three");
        assertThat(events).extracting(AuditEvent::status).containsExactly(201, 200, 422);
        assertThat(events).extracting(AuditEvent::method).containsOnly("POST");
        assertThat(events).extracting(AuditEvent::path).containsOnly("/transfers");
        assertThat(((Number) events.get(2).request().get("amount")).longValue()).isEqualTo(9000);
    }

    @Test
    void aBrokenBodyIsAuditedAsText() throws Exception {
        http.perform(post("/transfers")
                        .header("Idempotency-Key", "audit-broken")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest());

        assertThat(audit.findByIdempotencyKeyOrderByAt("audit-broken"))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.status()).isEqualTo(400);
                    assertThat(event.request()).containsExactly(entry("unreadable", "{not json"));
                });
    }

    @Test
    void aFieldNameWithADotCannotAvoidTheAuditLog() throws Exception {
        long olivia = ledger.createAccount("olivia").getId();
        String body = "{\"from\": " + externalId() + ", \"to\": " + olivia + ", \"amount\": 5, \"a.b\": 1}";

        http.perform(post("/transfers")
                        .header("Idempotency-Key", "audit-dot")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());

        assertThat(audit.findByIdempotencyKeyOrderByAt("audit-dot"))
                .singleElement()
                .satisfies(event -> assertThat(event.status()).isEqualTo(201));
    }
}
