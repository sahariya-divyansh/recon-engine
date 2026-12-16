package com.reconengine.ingestion.domain;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Nodal account statement line: {@code txn_time,narration,utr,type,amount}. Banks often leave the UTR
 * column empty and put the reference in a free-text narration such as
 * {@code UPI/CR/412345678901/RAHUL KUMAR/rahul@okbank}; the parser falls back to it. A credit with no
 * reference at all is still accepted and later matched on amount, payer and time.
 */
public final class BankStatementParser implements LineParser {

    private static final Pattern NARRATION =
            Pattern.compile("^UPI/CR/(?<rrn>[0-9]{12}|NA)?/(?<name>[^/]*)/(?<vpa>[^/\\s]+)$");

    @Override
    public String expectedHeader() {
        return "txn_time,narration,utr,type,amount";
    }

    @Override
    public ParsedLine parse(String line) {
        try {
            List<String> f = LineParser.fields(line, 5);
            String type = f.get(3).toUpperCase();
            if (type.equals("DR")) {
                return new ParsedLine.Skipped("debit line");
            }
            if (!type.equals("CR")) {
                return new ParsedLine.Rejected("unknown type: " + type);
            }
            String rrn = f.get(2).isEmpty() ? null : f.get(2);
            String payerVpa = null;
            Matcher narration = NARRATION.matcher(f.get(1));
            if (narration.matches()) {
                payerVpa = narration.group("vpa");
                String narrationRrn = narration.group("rrn");
                if (rrn == null && narrationRrn != null && !narrationRrn.equals("NA")) {
                    rrn = narrationRrn;
                }
            }
            if (rrn != null && !RRN.matcher(rrn).matches()) {
                return new ParsedLine.Rejected("invalid utr: " + rrn);
            }
            if (payerVpa != null && !VPA.matcher(payerVpa).matches()) {
                payerVpa = null;
            }
            return new ParsedLine.Accepted(
                    null, rrn, LineParser.positiveAmount(f.get(4)), payerVpa, "CREDIT", LineParser.timestamp(f.get(0)));
        } catch (RuntimeException e) {
            return new ParsedLine.Rejected(e.getMessage());
        }
    }
}
