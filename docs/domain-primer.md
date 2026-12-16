# UPI reconciliation in five minutes

**The players.** A payer pays a merchant through a payment aggregator (us). The request travels through
the **UPI switch run by NPCI** to the payer's bank, which debits the payer. The money settles into our
**nodal (escrow) account** at a sponsor bank, from which we later pay merchants.

**Three views of every transaction.**

| Source | What it is | Key fields |
|---|---|---|
| Internal | Our payment record, updated by API responses and callbacks | our payment id, status |
| NPCI report | The switch's daily settlement file | our payment id, **RRN**, status (SUCCESS / FAILED / DEEMED) |
| Bank statement | Credits on the nodal account | **UTR** (equal to the RRN for UPI), often only inside free-text narration |

The **RRN** (retrieval reference number, 12 digits) is assigned by the switch and is what links a bank
credit to a transaction. Banks do not always include it, which is why fuzzy matching exists.

**Why they disagree.** Timeouts are the root of most problems: the payer's bank debits, but the response
never reaches us, so our record says FAILED or PENDING while the money has moved. Files also arrive late
(T+1), contain duplicates, and occasionally carry credits nobody can explain.

**"Debited but failed".** When the payer was debited for a merchant payment that was never confirmed, the
**RBI circular on harmonisation of turnaround time (2019)** requires an automatic refund within **T+5**
days; other wrongful debits within T+1. After that the customer is owed **INR 100 per day** of delay. The
engine stamps every refundable break with its TAT deadline and reports breaches and compensation.

**DEEMED.** A transaction where the debit is confirmed but the credit leg timed out is "deemed approved"
and settles like a success.

**MDR.** The merchant discount rate is the fee we charge the merchant, in basis points; GST at 18% applies
to it. The ledger records gross, MDR, GST and net payable for every successful payment.
