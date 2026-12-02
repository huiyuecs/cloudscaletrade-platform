# CloudScaleTrade

**An event-driven paper trading platform with a React workspace and a Java / Kafka processing pipeline.**

Java 17 · Spring Boot · Apache Kafka · PostgreSQL · Redis · React · TypeScript · Docker · GitHub Actions

**Backend:** [Java / Spring Boot source](src/main/java/com/cloudscaletrade/) and [Maven configuration](pom.xml). **Frontend:** [React / TypeScript source](frontend/src/). The small Python files under `scripts/` are HTTP test, benchmark, and operator clients; they do not implement or serve the backend.

[Frontend demo](https://cloudscaletrade-elena-demo.goforreal-1179.chatgpt.site) · [Architecture decisions](docs/DESIGN.md) · [API reference](docs/API.md) · [中文说明](README.zh-CN.md)

## Try it

The **public frontend demo** opens immediately with a sample paper account. Buy or sell whole shares, inspect order states, compare positions, and inspect the cash ledger. Use **Reset demo** to restore the sample data. It stores sample trades in your browser and does **not** connect to the Java / Kafka backend or collect login credentials.

To see the **complete backend in action**, run the Docker stack below. That build uses real PostgreSQL transactions, Kafka topics and consumer groups, Redis caching, authenticated accounts, and account-scoped server-sent events.

All prices and funds are simulated: AAPL $200, MSFT $400, NVDA $150. There is no real-money trading, live market-data feed, or external exchange connection.

![CloudScaleTrade trading workspace](reports/frontend-demo-desktop.jpg)

## What the project demonstrates

- **Asynchronous order processing:** account-keyed Kafka events connect validation, paper execution, and portfolio settlement through separate consumer groups.
- **Consistency under failure:** transactional outbox, transactional inbox deduplication, order-state guards, unique trade/ledger constraints, and account row locks.
- **Recovery:** bounded consumer retries, persisted dead letters, stalled-order isolation, and audited administrator replay or compensation.
- **A usable full-stack application:** registration/login, isolated portfolios, buy/sell confirmation, cancellation before execution, paginated history, cash-ledger charts, and automatic status updates.
- **Operational visibility:** Spring Actuator, Prometheus, Grafana, reproducible HTTP checks and dependency-outage demonstrations.

## Architecture

The backend is a **modular monolith with independent Kafka consumer groups**, deployed as one Spring Boot application. Validation, execution, and portfolio processing are logical stages, not separately deployed microservices.

```mermaid
flowchart LR
    UI[React + TypeScript] -->|Cookie + CSRF / REST| API[Spring Boot API]
    API -->|One PostgreSQL transaction| O[(Orders + Outbox)]
    O --> R[Outbox Relay]
    R --> K1[orders.submitted]
    K1 -->|order-validation group| V[Validate + Reserve]
    V -->|Transaction + Outbox| K2[orders.validated]
    K2 -->|order-execution group| E[Record Paper Fill]
    E -->|Transaction + Outbox| K3[orders.executed]
    K3 -->|portfolio-updates group| P[Settle Cash + Positions + Ledger]
    P --> DB[(PostgreSQL)]
    DB --> SSE[Account-scoped SSE]
    SSE --> UI
    API --> Cache[(Redis Quote Cache)]
    K1 -. retries exhausted .-> DLT[Dead-letter Topics + Audit]
    K2 -. retries exhausted .-> DLT
    K3 -. retries exhausted .-> DLT
    DLT --> Ops[Admin Recovery]
    Ops --> O
```

Each topic has **6 partitions**, keyed by `accountId`; each processing stage has a separate consumer group and **3 consumers per application instance**. Kafka preserves order within a partition; this does not promise global ordering across topics or restoration of historical ordering after dead-letter replay.

### Transaction and delivery boundaries

1. The API commits a new order and outbox event in one PostgreSQL transaction. The same account-scoped `Idempotency-Key` and request body return the original order; a conflicting body returns HTTP 409.
2. The relay publishes outbox rows, waits for broker acknowledgement, then marks them published. A crash between acknowledgement and commit may publish again: delivery is **at least once**.
3. Each consumer commits its inbox marker, state transition, reservation/balance changes, and next outbox event atomically. The unique `(consumer_name, event_id)` inbox key deduplicates redelivery; state guards also reject repeated business transitions with a fresh event ID.
4. A consistent **account → order** row-lock order serializes competing balance decisions. Buys reserve cash; sells reserve shares. PostgreSQL is authoritative for both money and execution prices.
5. Settlement writes cash, holdings, cost basis, realized P&L, and a unique per-order cash-ledger entry in one transaction. Redis caches display quotes for 10 seconds and falls back to PostgreSQL; it never decides whether an order can spend funds.

The relay uses one PostgreSQL advisory-lock leader and serializes its publication batches. This is an explicit simplicity/ordering tradeoff that limits throughput; the implementation does not claim Kafka exactly-once delivery or unlimited horizontal scaling.

### Lifecycle and recovery

```mermaid
stateDiagram-v2
    [*] --> SUBMITTED
    SUBMITTED --> VALIDATED: Reserve cash or shares
    SUBMITTED --> REJECTED: Business validation fails
    VALIDATED --> EXECUTED: Record simulated trade
    EXECUTED --> SETTLED: Apply portfolio and ledger
    SUBMITTED --> CANCELLED
    VALIDATED --> CANCELLED: Release reservation
    SUBMITTED --> FAILED
    VALIDATED --> FAILED
    EXECUTED --> FAILED
    FAILED --> SUBMITTED: Replay submission
    FAILED --> VALIDATED: Replay execution
    FAILED --> EXECUTED: Replay settlement
    FAILED --> COMPENSATED: Unexecuted orders only
```

Listener failures retry 3 times at 1-second intervals before dead-letter routing. Dead letters are persisted for inspection. A watchdog isolates orders with no progress for 5 minutes. Replay creates a new event ID and records the operator/reason. Compensation releases only unexecuted reservations; once a trade exists, the order must resume settlement instead of being refunded blindly.

## Run the full application

**Prerequisite:** Docker Desktop / Engine with Docker Compose. The multi-stage Dockerfile builds both frontend and backend; no host Java or Node installation is required for this path.

```bash
git clone https://github.com/huiyuecs/cloudscaletrade-platform.git
cd cloudscaletrade-platform
docker compose --profile app up -d --build
```

Open **http://localhost:8080**. Choose **Create an account**, enter an email-format address and a password of at least 12 characters, and receive an isolated $100,000 paper account. Email verification is not required for this local demonstration. There are no default shared credentials.

First startup downloads container images and build dependencies. Check readiness with:

```bash
curl http://localhost:8080/actuator/health
docker compose logs -f app
```

Try buying 10 AAPL, then selling 2. After settlement the account has **$98,400 cash**, **8 AAPL**, and **$100,000 total account value** at the fixed demo price. Inspect Orders and Activity → Cash ledger to follow the same transaction through the UI.

```bash
# Stop this stack while preserving PostgreSQL data
docker compose --profile app --profile monitoring down
```

### Developer workflow

Requires Java 17+, Maven, Node.js 22, Python 3, and running Docker for integration tests.

```bash
cd frontend
npm ci
npm run build
cd ..
docker compose up -d --wait
mvn spring-boot:run
```

In another terminal, run `cd frontend && npm run dev` and open http://localhost:5173. Vite proxies `/api` to Spring Boot on port 8080. Stop a containerized `app` before starting the host application on the same port.

The public presentation build is separate: `cd frontend && npm run build:demo`. The default `npm run build` connects to the backend. Browser-demo state and arithmetic are illustrative; backend `BigDecimal` / PostgreSQL `NUMERIC` remain the authoritative financial implementation.

## Validation

Latest local verification: **December 2, 2026**. Evidence is saved in [reports/verification-2026-12-02.json](reports/verification-2026-12-02.json).

- **26 Java tests passed**, with 0 failures, errors, or skips, including real PostgreSQL and Kafka Testcontainers integration tests.
- **5 browser-demo logic tests passed**, covering ledger reconciliation, idempotent submission, cancellation, overspending/overselling, and invalid input.
- Default frontend and public-demo TypeScript / production builds passed.
- HTTP smoke test passed: registration, buy/sell settlement, idempotency replay/conflict, business rejection, and cash/trade/ledger reconciliation.
- Redis-stop fallback and Kafka-stop durable acceptance/recovery checks passed against the real Compose stack.
- Browser checks passed for the public demo and real backend registration/buy/sell flow; desktop and mobile screenshots are saved in `reports/`.

The latest [100-order / 8-concurrent-request local benchmark](reports/benchmark-100x8-2026-12-02.json) reconciled all **100 settled orders and 101 cash-ledger entries**. It measured **185.95 accepted requests/second**, **10.13 settled orders/second**, and **82.63 ms acceptance p95**. This is a single-account Docker experiment, with account-lock contention and polling delay; it is not a production capacity claim.

```bash
cd frontend
npm ci
npm run test:demo
npm audit --audit-level=high
npm run build
npm run build:demo
npm run build          # Restore the backend-connected build before Maven packaging
cd ..
mvn verify
python3 scripts/smoke.py
# Only on a local demo stack: temporarily stops and restores Redis / Kafka
python3 scripts/reliability_smoke.py
python3 scripts/benchmark.py --orders 100 --concurrency 8
```

GitHub Actions builds both frontend modes, runs the demo tests and dependency audit, then executes `mvn verify`. Docker-unavailable integration tests fail instead of being silently skipped. See the repository's Actions tab for remote CI status; local results do not imply a completed remote CI run.

Historical October 27 benchmark reports are retained under `reports/`. Those are single-account local observations, include HTTP polling delay, and are **not production throughput or SLA claims**. The current npm audit has low-severity development-tool advisories; there are no high/critical findings in the recorded audit.

## Monitoring and administration

```bash
docker compose --profile monitoring up -d
```

- Grafana: http://localhost:3000/d/cloudscaletrade
- Prometheus: http://localhost:9090
- Aggregate application metrics: http://localhost:8080/actuator/prometheus

Dashboards cover outbox backlog/age, failed orders, dead letters, settlement latency, and consumer lag. Optional monitoring is local-only and does not expose account balances.

To inspect recovery controls, register a local account, run `python3 scripts/promote_admin.py you@example.com`, then sign out and back in. Operations requires an ADMIN role; recovery actions require a reason and are audited. [API reference](docs/API.md) describes all routes and permissions.

## Project map

```text
frontend/                 React / TypeScript workspace and separate browser-demo adapter
src/main/java/            API, authentication, pipeline, outbox, lifecycle, observability
src/main/resources/       Application configuration and versioned Flyway migrations
src/test/                 Unit, HTTP and real PostgreSQL / Kafka integration tests
scripts/                  HTTP smoke, dependency recovery, benchmark and admin tools
monitoring/               Prometheus and provisioned Grafana configuration
docs/                     API, design decisions and interview walkthrough
reports/                  Dated verification evidence and UI screenshots
.github/workflows/ci.yml  Full-stack verification workflow
```

The Java trading platform is the current project. The earlier FastAPI analytics prototype has been removed from the current source tree and remains available in Git history. Its deployment manifests are not part of the trading stack.

## Scope and tradeoffs

This is a portfolio-grade paper-trading system. It has no live exchange matching, partial fills, fees, real funding, email verification, password reset, refresh-token rotation, or multi-region disaster recovery. JWTs last one hour and there is no server-side revocation store. Local secret omission generates a new signing key on restart; HTTPS deployments need a strong persistent `JWT_SECRET` and `SECURE_COOKIES=true`.

The supplied Compose configuration binds ports to localhost and uses one nonpersistent Kafka broker. Production operation would require persistent replicated messaging, managed secrets, protected monitoring, database backups, recovery exercises, and a separately designed scaling strategy. [Design notes](docs/DESIGN.md) explain these boundaries.

## License

[MIT](LICENSE).
