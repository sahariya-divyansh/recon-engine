# 0003: Money as integer paise

## Decision
Amounts are `long` paise in Java (`Money`) and `BIGINT` in PostgreSQL. Rupee strings from files are parsed
through `BigDecimal` and rejected if they have more than two decimal places. Arithmetic uses
`Math.addExact` and friends, so overflow throws instead of wrapping. Fees round half-up in one place
(`Money.basisPoints`).

## Why not `double` or `NUMERIC`
`double` cannot represent 0.10 exactly. `NUMERIC` would work in the database but `BigDecimal` everywhere in
Java is slower and its `equals` is scale-sensitive (`1.0 != 1.00`), a classic source of reconciliation bugs.
