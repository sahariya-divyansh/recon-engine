package com.reconengine.ingestion.domain;

import com.reconengine.shared.domain.Money;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.regex.Pattern;

/** Parses one data line of a statement file. Implementations never throw: bad input becomes Rejected. */
public interface LineParser {

    Pattern RRN = Pattern.compile("^[0-9]{12}$");
    Pattern VPA = Pattern.compile("^[a-zA-Z0-9.\\-_]{2,64}@[a-zA-Z]{2,64}$");

    String expectedHeader();

    ParsedLine parse(String line);

    static LineParser forSource(StatementSource source) {
        return switch (source) {
            case NPCI -> new NpciReportParser();
            case BANK -> new BankStatementParser();
        };
    }

    static List<String> fields(String line, int expected) {
        List<String> fields = Csv.split(line);
        if (fields.size() != expected) {
            throw new IllegalArgumentException("expected " + expected + " fields but found " + fields.size());
        }
        return fields;
    }

    static Instant timestamp(String text) {
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("bad timestamp: " + text);
        }
    }

    static long positiveAmount(String text) {
        long paise = Money.parseRupees(text).paise();
        if (paise <= 0) {
            throw new IllegalArgumentException("amount must be positive: " + text);
        }
        return paise;
    }
}
