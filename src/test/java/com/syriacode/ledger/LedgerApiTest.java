package com.syriacode.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
}
