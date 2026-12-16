package com.reconengine.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ParserTest {

    private final BankStatementParser bank = new BankStatementParser();
    private final NpciReportParser npci = new NpciReportParser();

    @Test
    void bankCreditWithUtrColumn() {
        var line = bank.parse(
                "2026-12-01T10:15:30+05:30,UPI/CR/412345678901/RAHUL KUMAR/rahul@okhdfc,412345678901,CR,\"1,234.50\"");
        assertThat(line)
                .isEqualTo(new ParsedLine.Accepted(
                        null,
                        "412345678901",
                        123_450,
                        "rahul@okhdfc",
                        "CREDIT",
                        java.time.Instant.parse("2026-12-01T04:45:30Z")));
    }

    @Test
    void bankCreditFallsBackToTheNarrationForTheReference() {
        var line = (ParsedLine.Accepted)
                bank.parse("2026-12-01T10:15:30+05:30,UPI/CR/412345678901/RAHUL/rahul@okhdfc,,CR,500.00");
        assertThat(line.rrn()).isEqualTo("412345678901");
    }

    @Test
    void bankCreditWithoutAnyReferenceIsKeptForFuzzyMatching() {
        var line =
                (ParsedLine.Accepted) bank.parse("2026-12-01T10:15:30+05:30,UPI/CR/NA/RAHUL/rahul@okhdfc,,CR,500.00");
        assertThat(line.rrn()).isNull();
        assertThat(line.payerVpa()).isEqualTo("rahul@okhdfc");
    }

    @Test
    void debitsAreSkippedAndGarbageIsRejected() {
        assertThat(bank.parse("2026-12-01T10:15:30+05:30,NEFT/PAYOUT,,DR,100.00"))
                .isInstanceOf(ParsedLine.Skipped.class);
        assertThat(bank.parse("not,a,statement")).isInstanceOf(ParsedLine.Rejected.class);
        assertThat(bank.parse("2026-12-01T10:15:30+05:30,UPI/CR/NA/X/x@ok,,CR,1.005"))
                .isInstanceOf(ParsedLine.Rejected.class);
    }

    @Test
    void npciLine() {
        var line = (ParsedLine.Accepted)
                npci.parse(
                        "0190f3a2-7c1b-7d3e-8a4f-1b2c3d4e5f60,412345678901,2026-12-01T10:15:30+05:30,rahul@okhdfc,shop@axis,250.00,DEEMED,RB");
        assertThat(line.status()).isEqualTo("DEEMED");
        assertThat(line.amountPaise()).isEqualTo(25_000);
    }

    @Test
    void npciRejectsBadReferencesAndStatuses() {
        assertThat(npci.parse("id,12AB,2026-12-01T10:15:30+05:30,a@ok,b@ok,1.00,SUCCESS,00"))
                .isInstanceOf(ParsedLine.Rejected.class);
        assertThat(npci.parse("id,412345678901,2026-12-01T10:15:30+05:30,a@ok,b@ok,1.00,MAYBE,00"))
                .isInstanceOf(ParsedLine.Rejected.class);
    }

    @Test
    void csvHandlesQuotedCommasAndEscapedQuotes() {
        assertThat(Csv.split("a,\"1,234.50\",\"say \"\"hi\"\"\",")).containsExactly("a", "1,234.50", "say \"hi\"", "");
    }
}
