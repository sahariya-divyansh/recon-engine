package com.reconengine.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.reconengine.refund.application.RefundService;
import com.reconengine.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/** The full operator journey over HTTP: upload, reconcile, review, approve, refund, audit. */
class ReviewWorkflowIT extends IntegrationTest {

    private static final String BANK_FILE = """
            txn_time,narration,utr,type,amount
            2026-11-16T11:00:00+05:30,UPI/CR/987654321012/MYSTERY PAYER/mystery@okicici,987654321012,CR,"2,500.00"
            2026-11-16T11:05:00+05:30,NEFT/SETTLEMENT/PAYOUT,,DR,"10,000.00"
            this line is corrupt
            """;

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    RefundService refunds;

    private long breakId;

    @BeforeEach
    void anUnidentifiedCreditAwaitsReview() throws Exception {
        upload(BANK_FILE)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.acceptedLines").value(1))
                .andExpect(jsonPath("$.skippedLines").value(1))
                .andExpect(jsonPath("$.rejectedLines").value(1));
        upload(BANK_FILE).andExpect(status().isConflict());

        mvc.perform(post("/api/v1/recon/runs?wait=true")
                        .with(httpBasic("operator", "operator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessDate\":\"2026-11-17\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        String page = mvc.perform(
                        get("/api/v1/breaks?type=UNIDENTIFIED_CREDIT").with(httpBasic("operator", "operator")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].status").value("AWAITING_REVIEW"))
                .andExpect(jsonPath("$.items[0].fundsLocation").value("SUSPENSE"))
                .andExpect(jsonPath("$.items[0].amountPaise").value(250_000))
                .andReturn()
                .getResponse()
                .getContentAsString();
        breakId = json.readTree(page).get("items").get(0).get("id").asLong();
        assertThat(balance("SUSPENSE")).isEqualTo(-250_000);
    }

    @Test
    void approvedRefundIsExecutedAndEveryStepIsAttributed() throws Exception {
        long proposalId = propose("operator", "REFUND", "Payer confirmed by phone; no matching order")
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString()
                .transform(body -> json.readTree(body).get("id").asLong());

        decide("operator", proposalId, "approve").andExpect(status().isForbidden());
        decide("supervisor", proposalId, "approve")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AUTO_RESOLVING"));

        while (refunds.processDue() > 0 || count("SELECT count(*) FROM refunds WHERE status <> 'SUCCEEDED'") > 0) {
            Thread.sleep(10);
        }

        mvc.perform(get("/api/v1/breaks/" + breakId).with(httpBasic("operator", "operator")))
                .andExpect(jsonPath("$.status").value("RESOLVED"));
        String history = mvc.perform(
                        get("/api/v1/breaks/" + breakId + "/history").with(httpBasic("operator", "operator")))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(history).contains("user:operator", "user:supervisor", "system:");
        assertThat(balance("SUSPENSE")).isZero();
        assertThat(balance("CUSTOMER_REFUND_PAYABLE")).isZero();
        assertThat(balance("NODAL_BANK")).isZero();
    }

    @Test
    void nobodyApprovesTheirOwnProposal() throws Exception {
        long proposalId = propose("supervisor", "REFUND", "looks like a customer payment")
                .andReturn()
                .getResponse()
                .getContentAsString()
                .transform(body -> json.readTree(body).get("id").asLong());

        decide("supervisor", proposalId, "approve").andExpect(status().isUnprocessableContent());
        decide("admin", proposalId, "reject")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AWAITING_REVIEW"));
    }

    @Test
    void anActionThatMakesNoFinancialSenseIsRefused() throws Exception {
        propose("operator", "WRITE_OFF", "not applicable").andExpect(status().isUnprocessableContent());
    }

    private ResultActions upload(String content) throws Exception {
        return mvc.perform(multipart("/api/v1/statements")
                .file(new MockMultipartFile("file", "bank-2026-11-16.csv", "text/csv", content.getBytes()))
                .param("source", "BANK")
                .param("businessDate", "2026-11-16")
                .with(httpBasic("operator", "operator")));
    }

    private ResultActions propose(String user, String action, String note) throws Exception {
        return mvc.perform(post("/api/v1/breaks/" + breakId + "/resolutions")
                .with(httpBasic(user, user))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"%s\",\"note\":\"%s\"}".formatted(action, note)));
    }

    private ResultActions decide(String user, long proposalId, String decision) throws Exception {
        return mvc.perform(post("/api/v1/breaks/" + breakId + "/resolutions/" + proposalId + "/" + decision)
                .with(httpBasic(user, user))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"checked\"}"));
    }

    private long balance(String account) {
        return count("SELECT coalesce(sum(balance_paise), 0) FROM account_balances WHERE account_code = ?", account);
    }
}
