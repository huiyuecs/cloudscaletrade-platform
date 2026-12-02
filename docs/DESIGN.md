# Design decisions and failure boundaries

The application is a modular monolith with three Kafka consumer groups. This makes local operation and cross-stage database transactions observable without pretending multiple deployables are necessary for correctness.

## Consistency boundary

PostgreSQL is authoritative. Every stage commits its inbox record, order state, balance/reservation mutation and next outbox event together. Kafka offset commits happen after the listener returns. A crash between database commit and offset commit causes redelivery; inbox uniqueness makes it harmless. A relay crash after broker acknowledgement but before published_at causes redelivery with the same event identity.

Account row locks serialize money/position decisions across API requests, workers, cancellation and recovery. Every mutation locks account before order. The relay has a single advisory-lock leader and waits for acknowledgements while holding its DB transaction; this prioritizes understandable ordering over throughput. Multi-account relay sharding or CDC would require a separate ordering and ownership design.

## State machine

Validation captures a price and reserves money/shares. Execution records a complete simulated trade. Settlement applies account/position changes and a unique immutable ledger entry. A late event for CANCELLED, COMPENSATED or FAILED is quarantined by a no-op transition. A fresh recovery event ID can restart an explicitly audited stage without relying on the identity of a poisoned message.

Only unexecuted reservations can be released. Once a trade exists, compensation cannot discard it: portfolio settlement must be replayed. A timeout preserves reservations, locks the account, rechecks last progress, and marks the order FAILED. An administrator investigates and explicitly chooses replay or compensation. A global outage can therefore create many failed orders; automatic broad refunds would be unsafe and are deliberately absent.

The existing monetary constraints prohibit negative balances and reservations. Ledger rows cannot duplicate a trade. Average cost basis is updated at settlement; a sell releases a proportional cost basis rounded to 4 decimal places, with a final full close consuming the exact remaining basis.

## Authentication

JWTs are signed with HS256, validated for signature, issuer and time, and held in HttpOnly cookies. Cookie authentication uses a dedicated filter so Spring's bearer-header CSRF exemption never silently disables cookie CSRF protection. Passwords use BCrypt cost 12. Accounts are looked up using the authenticated user ID on every account operation, including SSE subscription. Admin endpoints additionally require an ADMIN authority.

Tokens have a one-hour lifetime and no refresh/revocation store in this version. Local secret omission generates a new key on restart. A real deployment needs durable managed secrets, key rotation, revocation strategy, HTTPS and a trusted proxy policy.

## Observability and performance interpretation

Aggregate gauges read outbox backlog/age, FAILED orders and DLT counts. Settlement latency is recorded only after transaction commit. Spring's Kafka client metrics expose per-consumer lag. Prometheus polls every 10 seconds; dashboard p95 needs traffic within its rate window before returning a useful value.

The benchmark creates a private paper account, concurrently submits HTTP requests, polls terminal states, and reconciles cash, holdings and ledger count. End-to-end latency includes polling delay, and a single account intentionally serializes at the account row. These measurements are reproducible local observations, not an exchange throughput or production SLA claim.
