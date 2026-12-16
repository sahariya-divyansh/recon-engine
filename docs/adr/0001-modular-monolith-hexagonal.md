# 0001: Modular monolith with hexagonal modules

## Context
Reconciliation touches payments, a ledger, statement files, refunds and reporting. These change for
different reasons, but most operations must be atomic across several of them (a break, its ledger posting
and its refund request commit together).

## Decision
One deployable, split into modules by business capability: `ledger`, `payment`, `ingestion`, `recon`,
`refund`, `outbox`, `reporting`, plus `simulator` (sandbox NPCI and bank). Each module has three layers:

- `domain`: plain Java records and rules; no Spring, no SQL, no HTTP.
- `application`: use cases and **ports** (interfaces for anything external).
- `adapter`: web controllers, JDBC repositories, schedulers and gateways that implement the ports.

`ArchitectureTest` (ArchUnit) fails the build if a domain class imports Spring or JDBC, if application code
reaches into an adapter, if modules form a dependency cycle, or if anything depends on the simulator.

## Consequences
- Cross-module operations are local ACID transactions instead of sagas over a network.
- Modules can still be extracted into services later: the ports are already the seams.
- One database is shared. Modules own their tables by convention, not by separate schemas.
