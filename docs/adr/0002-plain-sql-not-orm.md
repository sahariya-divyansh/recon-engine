# 0002: Plain SQL through JdbcClient, no ORM

## Context
The heart of the system is bulk, set-based SQL: `COPY`, `unnest` batch inserts, data-modifying CTEs,
window functions, `FOR UPDATE SKIP LOCKED`, partial indexes, `ON CONFLICT` on partitioned tables. An ORM
hides exactly these, and its dirty checking and lazy loading are a liability when one run touches millions
of rows.

## Decision
Spring's `JdbcClient` / `JdbcTemplate` with hand-written SQL in adapter classes. Schema changes go through
Flyway migrations; the schema is designed first and carries the invariants (see ADR 0004).

## Consequences
- Every query is visible, reviewable and `EXPLAIN`-able.
- More mapping code (row mappers). Accepted: it is boring code, and records keep it short.
