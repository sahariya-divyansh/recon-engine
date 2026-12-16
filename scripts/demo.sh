#!/usr/bin/env bash
# End-to-end demo against a running instance (make up): generates a business day full of realistic
# discrepancies, reconciles it, lets the refund worker run, and prints the reports.
set -euo pipefail

BASE=${BASE:-http://localhost:8080}
DAY=${DAY:-$(date -d 'yesterday' +%F 2>/dev/null || date -v-1d +%F)}
NEXT=$(date -d "$DAY + 1 day" +%F 2>/dev/null || date -j -v+1d -f %F "$DAY" +%F)
TX=${TX:-50000}

call() { curl -sS -u "$1" -H 'Content-Type: application/json' "${@:2}"; echo; }

echo "==> Generating $TX transactions for $DAY (payments, NPCI report, bank statement)"
call admin:admin -X POST "$BASE/api/v1/simulator/days" -d "{\"businessDate\":\"$DAY\",\"transactions\":$TX,\"seed\":42}" | jq '{scenarioCounts, ingestion: [.ingestion[] | {source, acceptedLines, rejectedLines, skippedLines}]}'

echo "==> Reconciling $DAY, then $NEXT (after the settlement window)"
call operator:operator -X POST "$BASE/api/v1/recon/runs?wait=true" -d "{\"businessDate\":\"$DAY\"}" | jq '{status, stats}'
call operator:operator -X POST "$BASE/api/v1/recon/runs?wait=true" -d "{\"businessDate\":\"$NEXT\"}" | jq '{status, stats}'

echo "==> Waiting for the refund worker"
sleep 8

echo "==> Daily summary"
call operator:operator "$BASE/api/v1/reports/recon-summary?from=$DAY&to=$DAY" | jq .
echo "==> Breaks by type and age"
call operator:operator "$BASE/api/v1/reports/break-aging" | jq -c '.[]'
echo "==> Refund turnaround (RBI TAT)"
call operator:operator "$BASE/api/v1/reports/refund-tat" | jq .
echo "==> Ledger proof: nodal balance = bank credits booked - refunds paid"
call operator:operator "$BASE/api/v1/reports/nodal-proof" | jq .
echo "==> Trial balance (must be zero)"
call operator:operator "$BASE/api/v1/ledger/trial-balance" | jq '{totalPaise}'
