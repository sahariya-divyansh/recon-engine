package com.reconengine.ingestion.domain;

import java.util.List;
import java.util.Set;

/**
 * NPCI settlement report line: {@code txn_id,rrn,txn_time,payer_vpa,payee_vpa,amount,status,response_code}.
 * DEEMED (deemed approved: debit confirmed, credit leg timed out) is settled like SUCCESS.
 */
public final class NpciReportParser implements LineParser {

    private static final Set<String> STATUSES = Set.of("SUCCESS", "FAILED", "DEEMED");

    @Override
    public String expectedHeader() {
        return "txn_id,rrn,txn_time,payer_vpa,payee_vpa,amount,status,response_code";
    }

    @Override
    public ParsedLine parse(String line) {
        try {
            List<String> f = LineParser.fields(line, 8);
            String txnRef = f.get(0);
            String rrn = f.get(1);
            String status = f.get(6).toUpperCase();
            if (txnRef.isEmpty()) {
                return new ParsedLine.Rejected("missing txn_id");
            }
            if (!RRN.matcher(rrn).matches()) {
                return new ParsedLine.Rejected("invalid rrn: " + rrn);
            }
            if (!STATUSES.contains(status)) {
                return new ParsedLine.Rejected("unknown status: " + status);
            }
            if (!VPA.matcher(f.get(3)).matches()) {
                return new ParsedLine.Rejected("invalid payer_vpa: " + f.get(3));
            }
            return new ParsedLine.Accepted(
                    txnRef, rrn, LineParser.positiveAmount(f.get(5)), f.get(3), status, LineParser.timestamp(f.get(2)));
        } catch (RuntimeException e) {
            return new ParsedLine.Rejected(e.getMessage());
        }
    }
}
