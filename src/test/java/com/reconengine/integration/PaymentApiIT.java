package com.reconengine.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.reconengine.payment.application.PaymentService;
import com.reconengine.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

class PaymentApiIT extends IntegrationTest {

    private static final String BODY = """
            {"merchantId":"M_SHOP","merchantOrderId":"%s","payerVpa":"rahul@okhdfc","amountPaise":%d}
            """;

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    PaymentService payments;

    @BeforeEach
    void merchant() {
        jdbc.update("INSERT INTO merchants (id, name, vpa, mdr_bps) VALUES ('M_SHOP', 'Shop', 'shop@axis', 150)");
    }

    @Test
    void retriedRequestReplaysTheFirstResponseInsteadOfChargingTwice() throws Exception {
        String first = create("key-1", "order-1", 10_000)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String second = create("key-1", "order-1", 10_000)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(second).isEqualTo(first);
        assertThat(count("SELECT count(*) FROM payments")).isEqualTo(1);
    }

    @Test
    void reusingAKeyForADifferentRequestIsRejected() throws Exception {
        create("key-1", "order-1", 10_000).andExpect(status().isCreated());
        create("key-1", "order-1", 99_999).andExpect(status().isUnprocessableContent());
    }

    @Test
    void concurrentDuplicatesCreateExactlyOnePayment() throws Exception {
        List<Callable<Integer>> requests = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            requests.add(() -> create("same-key", "order-1", 10_000)
                    .andReturn()
                    .getResponse()
                    .getStatus());
        }
        List<Integer> statuses = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(20)) {
            for (var f : pool.invokeAll(requests)) {
                statuses.add(f.get());
            }
        }

        assertThat(statuses).allMatch(s -> s == 201 || s == 409).contains(201);
        assertThat(count("SELECT count(*) FROM payments")).isEqualTo(1);
    }

    @Test
    void duplicateAndContradictingCallbacksAreHarmless() throws Exception {
        String id = paymentId(create("key-1", "order-1", 10_000).andReturn());

        for (int i = 0; i < 3; i++) {
            callback(id, "SUCCESS")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("SUCCESS"));
        }
        callback(id, "FAILED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"));

        assertThat(count("SELECT count(*) FROM journal_entries WHERE idempotency_key = ?", "payment-success:" + id))
                .isEqualTo(1);
        assertThat(count("SELECT balance_paise FROM account_balances WHERE account_code = 'MDR_INCOME'"))
                .isEqualTo(-150);
        assertThat(jdbc.queryForObject(
                        "SELECT actor FROM audit_log WHERE table_name = 'payments' AND row_id = ? ORDER BY id DESC LIMIT 1",
                        String.class,
                        id))
                .isEqualTo("user:switch");
    }

    @Test
    void stuckPaymentsAreResolvedByStatusChecks() throws Exception {
        String id = paymentId(create("key-1", "order-1", 10_000).andReturn());
        jdbc.update("UPDATE payments SET next_status_check_at = now() - interval '1 second' WHERE id = ?::uuid", id);

        assertThat(payments.checkStuckPayments()).isEqualTo(1);

        String status = jdbc.queryForObject("SELECT status FROM payments WHERE id = ?::uuid", String.class, id);
        assertThat(status).isIn("SUCCESS", "FAILED");
    }

    @Test
    void rolesAreEnforced() throws Exception {
        mvc.perform(get("/api/v1/breaks")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/breaks").with(httpBasic("merchant", "merchant")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/breaks").with(httpBasic("operator", "operator")))
                .andExpect(status().isOk());
    }

    private org.springframework.test.web.servlet.ResultActions create(String key, String orderId, long amount)
            throws Exception {
        return mvc.perform(post("/api/v1/payments")
                .with(httpBasic("merchant", "merchant"))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY.formatted(orderId, amount)));
    }

    private org.springframework.test.web.servlet.ResultActions callback(String id, String status) throws Exception {
        return mvc.perform(post("/api/v1/switch/callbacks")
                .with(httpBasic("switch", "switch"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"paymentId\":\"%s\",\"rrn\":\"412345678901\",\"status\":\"%s\"}".formatted(id, status)));
    }

    private String paymentId(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString())
                .get("id")
                .asString();
    }
}
