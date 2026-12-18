# Digital Bank

[![CI](https://github.com/abdullaabdullayev/digital-bank/actions/workflows/ci.yml/badge.svg)](https://github.com/abdullaabdullayev/digital-bank/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F?logo=springboot&logoColor=white)
![Kafka](https://img.shields.io/badge/Apache%20Kafka-231F20?logo=apachekafka&logoColor=white)
![Redis](https://img.shields.io/badge/Redis-DC382D?logo=redis&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?logo=postgresql&logoColor=white)
![SOAP](https://img.shields.io/badge/SOAP-Spring%20WS-6DB33F)
![Kubernetes](https://img.shields.io/badge/Kubernetes-326CE5?logo=kubernetes&logoColor=white)

A microservices core-banking platform: customer accounts with a double-entry ledger, money
transfers coordinated through **Kafka** (saga pattern), **Redis** for idempotency, caching and
rate limiting, a **SOAP** exchange-rate service, and **Kubernetes** deployment.

> Built in stages. Each stage is a separate pull request with tests and CI; see the [roadmap](#roadmap).

## Target architecture

```mermaid
flowchart LR
    client([Client]) --> gw[API Gateway]
    gw -.token check.-> kc[(Keycloak)]
    gw -.rate limit.-> redis[(Redis)]
    account -.profile cache.-> redis

    gw --> account[account-service]
    gw --> transfer[transfer-service]
    gw --> notification[notification-service]

    transfer -- SOAP --> fx[exchange-rate-service]
    fx -.daily rates.-> cbar[(CBAR)]
    fx -.cache.-> redis
    transfer -.idempotency keys.-> redis

    transfer -- debit / credit / refund commands --> kafka{{Kafka}}
    kafka --> account
    account -- command outcomes --> kafka
    transfer -- transfer.lifecycle --> kafka
    kafka -- transfer.lifecycle --> notification

    account --- adb[(account_db)]
    transfer --- tdb[(transfer_db)]
    notification --- ndb[(notification_db)]
```

| Service | Responsibility | Status |
|---|---|---|
| `common` | Money type, RFC 7807 errors, Kafka message contracts, shared resource-server security | ✅ |
| `messaging` | Transactional outbox, idempotent consumers, retry and dead-letter handling | ✅ |
| [`account-service`](#account-service) | Customers, accounts, double-entry ledger, balances | ✅ |
| [`gateway`](#security) | Single entry point, JWT validation, request ids, Redis rate limiting | ✅ |
| [`transfer-service`](#transfer-service-and-the-kafka-saga) | Transfer API, Kafka saga orchestration, idempotency keys | ✅ |
| [`exchange-rate-service`](#exchange-rate-service-soap) | SOAP endpoint (WSDL-first), official CBAR rates | ✅ |
| `exchange-rate-contract` | WSDL, XSD and the JAXB classes generated from them, shared by server and client | ✅ |
| [`notification-service`](#notification-service) | In-app inbox fed by transfer outcomes from Kafka | ✅ |

## Design principles

- **Money is never a `double`.** [`Money`](common/src/main/java/com/digitalbank/common/money/Money.java)
  wraps `BigDecimal` with the currency's scale and banker's rounding, and refuses to mix currencies
  without an explicit conversion.
- **One error format everywhere.** Every service returns RFC 7807 `application/problem+json` with a
  stable `code` field ([`GlobalExceptionHandler`](common/src/main/java/com/digitalbank/common/error/GlobalExceptionHandler.java)),
  registered automatically through Spring Boot auto-configuration. Internal messages never leak on 500s.
- **Database per service.** Each service owns its schema; services integrate only through APIs and events.
- **Explicit Kafka topics.** Auto topic creation is disabled; services declare the topics they use.

## account-service

Customers open accounts in AZN, USD or EUR. Each account gets a generated Azerbaijani IBAN
(`AZkk DGBK nnnn…`, ISO 7064 MOD 97-10 check digits).

**Double-entry ledger.** A balance never changes on its own. Every deposit or withdrawal is a
*posting* with two ledger entries of the same amount: one account is debited, another is credited.
The counterpart of cash operations is the bank's internal `GL-CASH-<currency>` account, so the
sum of all balances in a currency is always zero. Entries are append-only and store
`balance_after`, which makes a statement a single indexed query.

**Concurrency.** Customer accounts use optimistic locking (`@Version`): if two requests change the
same account at once, one wins and the other gets `409 CONCURRENT_UPDATE` and can retry, so no
update is ever lost. The internal cash account, which every posting touches, is locked
pessimistically instead, so unrelated customers never conflict with each other. A database
`CHECK` constraint is the last line of defence against a negative customer balance.

| Method | Path | Description | Who |
|---|---|---|---|
| `POST` | `/api/v1/customers` | Register a customer | customer (self), staff |
| `GET` | `/api/v1/customers/me` | Own customer profile | customer |
| `GET` | `/api/v1/customers/{id}` | Get a customer (cached) | owner, staff |
| `PUT` | `/api/v1/customers/{id}/contact` | Change name and e-mail, evicts the cache | owner, staff |
| `GET` | `/api/v1/customers/{id}/accounts` | List a customer's accounts | owner, staff |
| `POST` | `/api/v1/accounts` | Open an account | owner, staff |
| `GET` | `/api/v1/accounts/{id}` | Get an account | owner, staff |
| `GET` | `/api/v1/accounts/{id}/balance` | Current balance | owner, staff |
| `POST` | `/api/v1/accounts/{id}/deposits` | Deposit cash | staff |
| `POST` | `/api/v1/accounts/{id}/withdrawals` | Withdraw cash | staff |
| `POST` | `/api/v1/accounts/{id}/close` | Close an account (balance must be zero) | staff |
| `GET` | `/api/v1/accounts/{id}/entries` | Statement, newest first, paged | owner, staff |

*Staff* means the `TELLER` or `ADMIN` role; *owner* is the customer whose login is linked to the data.

Errors use the shared problem format with codes such as `INSUFFICIENT_FUNDS` (422),
`NON_ZERO_BALANCE`, `ACCOUNT_NOT_ACTIVE`, `CONCURRENT_UPDATE` (409) and `UNSUPPORTED_CURRENCY` (400).

Code layout (`com.digitalbank.account`): `controller`, `service`, `repository`, `model` (JPA
entities), `dto`, `exception`, `security`, `iban`, `config`. The schema is owned by Flyway; Hibernate only
validates it.

Tests: domain unit tests, IBAN tests, access-control tests for every role, and Testcontainers integration tests that run the whole API
against PostgreSQL, including 20 parallel withdrawals that must never overdraw the account and a
check that the ledger stays balanced.

## transfer-service and the Kafka saga

A transfer touches two accounts, but each service owns its own database, so there is no single
database transaction to wrap it in. It runs as an **orchestrated saga** instead: transfer-service
stores the transfer and decides every step; account-service executes commands and reports back.

```mermaid
sequenceDiagram
    participant C as Client
    participant T as transfer-service
    participant K as Kafka
    participant A as account-service
    C->>T: POST /transfers (Idempotency-Key)
    T->>T: save PENDING + DEBIT command in outbox (one tx)
    T-->>C: 202 Accepted
    T->>K: transfer.commands: DEBIT source
    K->>A: DEBIT
    A->>A: source -> GL-TRANSIT, event in outbox (one tx)
    A->>K: transfer.events: DEBIT succeeded
    K->>T: DEBITED, CREDIT command in outbox
    T->>K: transfer.commands: CREDIT target
    K->>A: CREDIT
    A->>K: transfer.events: CREDIT succeeded / rejected
    K->>T: COMPLETED, or REFUND source -> COMPENSATED
```

States: `PENDING → DEBITED → COMPLETED`; a rejected debit ends in `FAILED`; a rejected credit
triggers a refund (`COMPENSATING → COMPENSATED`). Between the two steps the money sits in the
bank's `GL-TRANSIT-<currency>` ledger account, so the books balance at every moment.

How it stays correct when things go wrong:

- **Transactional outbox** ([`messaging`](messaging/src/main/java/com/digitalbank/messaging)). A
  message is written to `outbox_messages` in the same transaction as the change it describes, and a
  relay publishes it. A crash can no longer lose a message or publish one for a rolled-back change.
  Rows are claimed with `FOR UPDATE SKIP LOCKED`, so several instances can relay in parallel.
- **Idempotent consumers.** Delivery is at-least-once, so each consumer records message ids in
  `processed_messages` in the same transaction as its work. A redelivered command is skipped: money
  never moves twice. The tests deliver every event twice to prove it.
- **Business rejections are events, not errors.** Insufficient funds, a closed or foreign account,
  or a currency mismatch produce a `rejected` event with a reason code. Only technical failures are
  retried (exponential backoff), and records that still fail, such as malformed JSON, go to a
  `<topic>-dlt` dead-letter topic instead of blocking the partition.
- **Ordering.** Commands are keyed by account id and events by transfer id, so messages about the
  same account or transfer stay in order within a partition.
- **Ownership without a synchronous call.** A customer's DEBIT command carries their login;
  account-service rejects it with `NOT_ACCOUNT_OWNER` if the source account is not theirs.
- **Idempotency-Key header.** Retrying `POST /transfers` with the same key returns the original
  transfer (`Idempotent-Replayed: true`); reusing a key for a different request is a `422`, and a
  duplicate that arrives while the first request is still running gets `409 REQUEST_IN_PROGRESS`
  (see [Redis](#redis)).

| Method | Path | Description | Who |
|---|---|---|---|
| `POST` | `/api/v1/transfers` | Start a transfer, returns `202` with status `PENDING` | customer (own source account), staff |
| `GET` | `/api/v1/transfers/{id}` | Transfer with its saga status and failure reason | initiator, staff |
| `GET` | `/api/v1/transfers` | List transfers, newest first | own (customer), all (staff) |

**Cross-currency transfers.** Send `targetCurrency` when the target account has another currency.
transfer-service prices the transfer through the SOAP exchange-rate service *before* storing it and
fixes the rate on the transfer: the source is debited `amount` in `currency`, the target is credited
`creditAmount` in `targetCurrency`, and a refund returns the original amount, so a rate change during
the saga cannot create or lose money. If no rate can be obtained the request fails with
`503 EXCHANGE_RATE_UNAVAILABLE` and nothing is stored. A wrong `targetCurrency` is caught by
account-service (`CURRENCY_MISMATCH`) and compensated like any rejected credit.

## exchange-rate-service (SOAP)

A SOAP web service (Spring Web Services) on port 8083 that serves the official rates of the
**Central Bank of Azerbaijan (CBAR)**. It is internal: only transfer-service calls it, and the
gateway does not route to it.

- **Contract first.** The [WSDL](exchange-rate-contract/src/main/resources/wsdl/exchange-rates.wsdl)
  and its [XSD](exchange-rate-contract/src/main/resources/wsdl/exchange-rate-types.xsd) are written by
  hand. Gradle generates the JAXB classes from the XSD (`xjc`) for both the service and its client,
  so they cannot drift apart. Served at `/ws/exchange-rates.wsdl`.
- **Operations:** `GetExchangeRate` (any pair, optional date), `ConvertAmount`, `ListRates`.
- **Schema validation.** Every request and response is validated against the XSD; a request such as
  `<sourceCurrency>usd</sourceCurrency>` or a negative amount gets a Client fault before it reaches
  the code.
- **Faults with codes.** Errors are SOAP faults with a machine-readable `<fx:code>` detail:
  `UNKNOWN_CURRENCY` (Client fault) or `RATES_UNAVAILABLE` (Server fault). transfer-service maps them
  to `422 UNSUPPORTED_CURRENCY_PAIR` and `503 EXCHANGE_RATE_UNAVAILABLE`.
- **Rates.** CBAR publishes one XML file per day (`https://www.cbar.az/currencies/dd.MM.yyyy.xml`),
  AZN per unit (some currencies per 100 units). Rates between two foreign currencies are cross rates
  through AZN; conversions are computed unrounded and rounded once, half-even, to 2 decimals.
- **Resilience.** Each day's table is cached in Redis for 6 hours, so CBAR is called about once a day.
  If a day cannot be loaded, the latest of the previous 3 days is used and the response says which
  day applied. The client has connect and read timeouts. The CBAR file is parsed with DOCTYPE and
  external entities disabled (XXE protection).

```bash
curl -s -H "Content-Type: text/xml" http://localhost:8083/ws -d '
<soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:fx="http://digitalbank.com/fx/v1">
  <soapenv:Body>
    <fx:ConvertAmountRequest>
      <fx:sourceCurrency>USD</fx:sourceCurrency><fx:targetCurrency>AZN</fx:targetCurrency><fx:amount>100.00</fx:amount>
    </fx:ConvertAmountRequest>
  </soapenv:Body>
</soapenv:Envelope>'
```

## notification-service

When a saga ends, transfer-service publishes a `TransferLifecycleEvent` to `transfer.lifecycle`
(through the outbox, in the same transaction that stores the final status). Unlike the saga topics,
this is a public domain event: other services can react to it without knowing how the saga works.

notification-service (port 8084, own `notification_db`) turns each outcome into a message in the
initiator's inbox:

| Outcome | Notification |
|---|---|
| `COMPLETED` | "Your transfer of 25.00 AZN was completed." (cross-currency: also what the recipient received) |
| `FAILED` | the reason in plain words, e.g. "not enough funds", and that no money moved |
| `COMPENSATED` | the transfer could not be delivered and the money was returned |
| `COMPENSATION_FAILED` | the bank is reviewing it; no action needed |

- **Exactly one notification per outcome.** The event id is recorded in `processed_messages` in the
  same transaction as the notification, and `(transfer_id, type)` is unique as a second guard.
- **Malformed events** go to `transfer.lifecycle-dlt` instead of blocking the partition.
- **Privacy.** The recipient is always the caller's token `sub`. Someone else's notification answers
  `404`, like a missing one, so ids cannot be probed.

| Method | Path | Description |
|---|---|---|
| `GET` | `/api/v1/notifications?unreadOnly=true` | My notifications, newest first |
| `GET` | `/api/v1/notifications/unread-count` | Unread count, for a badge |
| `POST` | `/api/v1/notifications/{id}/read` | Mark one as read |
| `POST` | `/api/v1/notifications/read-all` | Mark all as read |

## Redis

Redis is used only where a lost or stale value is harmless, and every use **fails open**: if Redis
is down, the bank keeps working, just without the shortcut.

| Use | Where | How | If Redis is down |
|---|---|---|---|
| **Rate limiting** | gateway | Token bucket per user (`RequestRateLimiter`, Lua script, atomic). Creating transfers: 10 per minute; other calls: 20/s with bursts of 40. Over the limit: `429` problem+json with `code: RATE_LIMITED` and `Retry-After` | requests are allowed |
| **Idempotency keys** | transfer-service | `SET NX` claims the key for 30 s, then stores the transfer id for 24 h. A concurrent duplicate is stopped before it reaches the database | the database unique constraint on `(initiated_by, idempotency_key)` decides alone |
| **Profile cache** | account-service | `@Cacheable` customer profiles, 10 min TTL, JSON of the response DTO under versioned keys `account-service:v1:<cache>::<key>`; evicted after the commit when the profile changes | reads go to PostgreSQL |
| **Distributed lock** | `messaging` | ShedLock: only one instance of a service runs the outbox relay at a time | the relay runs without the lock; `FOR UPDATE SKIP LOCKED` still prevents double sending |

**What is deliberately not cached:** balances and ledger entries. A bank must never show a stale
balance, and reading one is a single primary-key lookup anyway. Rate limits are configurable through
environment variables (`RATE_LIMIT_TRANSFER_*`, `RATE_LIMIT_DEFAULT_*`).

## Observability

Every service exposes Prometheus metrics at `/actuator/prometheus` and creates OpenTelemetry traces
(Micrometer Tracing), exported over OTLP to Grafana Tempo.

- **One trace across services, Kafka and the outbox.** Kafka observation puts the trace context in
  record headers. The outbox would normally break the trace, because the relay publishes later on
  another thread. So the writer stores the W3C `traceparent` with the message, and the relay
  continues that trace when it sends
  ([`OutboxTracing`](messaging/src/main/java/com/digitalbank/messaging/OutboxTracing.java)).
  A transfer is then one trace: `POST /transfers` → outbox → `transfer.commands` →
  account-service → `transfer.events` → saga → `transfer.lifecycle` → notification-service.
- **Logs carry the trace id** (`[transfer-service] [traceId-spanId]`), so a log line leads to its trace.
- **Business metrics,** not only technical ones:

| Metric | Meaning |
|---|---|
| `bank_transfers_started_total{cross_currency}` | transfers accepted |
| `bank_transfers_finished_total{status, cross_currency}` | final outcomes; `COMPENSATION_FAILED` must stay 0 |
| `bank_transfer_duration_seconds` | saga time from creation to the final state (histogram) |
| `bank_outbox_pending{application}` | messages written but not yet sent to Kafka |
| `bank_kafka_dead_letters_total{topic}` | records moved to a dead-letter topic |
| `bank_cbar_requests_total{outcome}` | official rate downloads, success or failure |
| `bank_notifications_created_total{type}` | inbox messages created |

- **Counted after commit:** transfer metrics are recorded only when the transaction commits, so a
  rolled-back step is never counted.
- **Alerts** ([`alerts.yml`](infra/observability/alerts.yml)): a transfer that needs manual action,
  a growing outbox, dead letters, a 5xx rate above 5%, CBAR unavailable, a service down.
- **Dashboard** ([`digital-bank-overview.json`](infra/observability/grafana/dashboards/digital-bank-overview.json)),
  provisioned automatically. It shows outcomes, saga latency, outbox and dead letters, request rate,
  p95 latency, 5xx and JVM heap. Latency exemplars link straight to the trace in Tempo.

```bash
docker compose --profile observability up -d   # Prometheus :9090, Grafana :3000 (admin / GRAFANA_ADMIN_PASSWORD), Tempo :3200
export MANAGEMENT_OTLP_TRACING_ENDPOINT=http://localhost:4318/v1/traces   # before bootRun, to export traces
```

## Kubernetes

The services ship as container images and run on Kubernetes with plain manifests and Kustomize
([`k8s/`](k8s)).

**Images.** One [`Dockerfile`](Dockerfile) builds every service (`--build-arg SERVICE=gateway`).
The Gradle stage is identical for all services, so Docker builds it once and reuses it. The runtime
image is a JRE with the Spring Boot layers extracted (dependencies first, application classes last),
so a code change only rebuilds the small top layer. The process runs as a non-root user (uid 10001)
and sizes its heap from the container memory limit (`-XX:MaxRAMPercentage=75`).

```
k8s/
├── base/                  everything the bank needs, in namespace digital-bank
│   ├── infra/             PostgreSQL, Kafka (KRaft), Redis, Keycloak
│   ├── services/          the five Spring Boot services
│   ├── config.yaml        shared settings (ConfigMap)
│   └── network-policies.yaml
├── overlays/
│   ├── local/             kind: local images, NodePorts, secrets from a git-ignored file
│   └── production/        GHCR images, 2+ replicas, HPA, PodDisruptionBudget, TLS ingress
└── kind-up.sh             build images, create the cluster, deploy, wait until ready
```

| Concern | How it is handled |
|---|---|
| **Health** | startup probe (up to 3 min for Flyway and Kafka), then liveness on `/actuator/health/liveness` and readiness on `/actuator/health/readiness` |
| **Zero-downtime deploys** | rolling update with `maxUnavailable: 0`; a `preStop` pause lets traffic drain, then Spring shuts down gracefully (`SERVER_SHUTDOWN=graceful`) |
| **Scaling** | HPA on 70% CPU, 2–6 pods, slow scale-in to avoid flapping; pods spread across nodes |
| **Availability** | PodDisruptionBudget: a node drain never stops the last pod of a service |
| **Pod security** | non-root, read-only root filesystem (only `/tmp` is writable), all Linux capabilities dropped, seccomp `RuntimeDefault`, no service-account token |
| **Network** | default-deny ingress; only the gateway and Keycloak are reachable from outside, PostgreSQL only from the services that own a database, the SOAP service only from transfer-service |
| **Secrets** | never in Git: the local overlay generates them from `secrets.env`, production expects them from the platform (External Secrets / Sealed Secrets) |
| **Tokens** | Keycloak issues tokens for its public address; services check that issuer but download signing keys inside the cluster (`jwk-set-uri`) |

Kubernetes injects variables like `KAFKA_PORT=tcp://...` for every Service, which the Kafka image and
Spring would read as configuration, so every pod sets `enableServiceLinks: false`.

Run it locally (needs Docker, [kind](https://kind.sigs.k8s.io) and kubectl):

```bash
./k8s/kind-up.sh                         # gateway http://localhost:8080, Keycloak http://localhost:8180
kubectl -n digital-bank get pods
kind delete cluster --name digital-bank  # remove everything
```

CI builds all five images, checks that they run as non-root, and validates both overlays against
the Kubernetes 1.31 API schema with kubeconform.

## Security

Authentication is delegated to **Keycloak** (OpenID Connect). The `digital-bank` realm, with its
roles, client and demo users, lives in [`infra/keycloak/digital-bank-realm.json`](infra/keycloak/digital-bank-realm.json)
and is imported automatically.

```mermaid
sequenceDiagram
    participant C as Client
    participant K as Keycloak
    participant G as Gateway :8080
    participant A as account-service :8081
    C->>K: log in (authorization code + PKCE)
    K-->>C: access token (JWT, 5 min)
    C->>G: GET /api/v1/accounts/{id} + Bearer token
    G->>G: verify signature (JWKS), issuer, expiry; add X-Request-Id
    G->>A: forward request with the same token
    A->>A: verify token again, map realm roles, @PreAuthorize ownership check
    A-->>C: 200, or 401 / 403 as problem+json
```

- **Defence in depth.** The gateway rejects calls without a valid token, and every service validates
  the token again, so a request that bypasses the gateway gets nothing.
- **Roles** come from the token's `realm_access.roles` claim: `CUSTOMER`, `TELLER`, `ADMIN`.
  Keycloak's built-in roles are ignored.
- **Ownership.** A customer profile is linked to a login through the token's `sub` claim. A customer
  sees only their own data; someone else's account and a non-existent one both return `403`, so ids
  cannot be probed.
- **Correlation ids.** The gateway sets `X-Request-Id` (keeping a client value only if it is safe)
  and returns it on every response, including `401`.

Demo users (local only): `alice` / `alice` and `bob` / `bob` (customers), `teller` / `teller`,
`bank-admin` / `bank-admin`.

```bash
TOKEN=$(curl -s -d grant_type=password -d client_id=bank-app -d username=alice -d password=alice \
  http://localhost:8180/realms/digital-bank/protocol/openid-connect/token | jq -r .access_token)
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/customers/me
```

The password grant is enabled only to make local testing easy; real clients use the authorization
code flow with PKCE.

## Getting started

Prerequisites: JDK 21 and Docker.

```bash
cp .env.example .env            # set the passwords
docker compose up -d            # PostgreSQL, Kafka (KRaft), Redis, Keycloak (http://localhost:8180)
docker compose --profile tools up -d   # optional: Kafka UI on http://localhost:8090
docker compose --profile observability up -d   # optional: Prometheus, Grafana, Tempo (see Observability)
./gradlew build                 # compile and run all tests
./gradlew :account-service:bootRun   # API docs: http://localhost:8081/swagger-ui.html
./gradlew :transfer-service:bootRun  # http://localhost:8082/swagger-ui.html
./gradlew :exchange-rate-service:bootRun  # SOAP: http://localhost:8083/ws/exchange-rates.wsdl
./gradlew :notification-service:bootRun   # http://localhost:8084/swagger-ui.html
./gradlew :gateway:bootRun           # public entry point: http://localhost:8080
```

PostgreSQL creates one database per service on first start (`account_db`, `transfer_db`,
`notification_db`, `keycloak_db`).

## Roadmap

- [x] **Stage 0**: Gradle multi-module skeleton, shared `common` module, Docker Compose infrastructure, CI
- [x] **Stage 1**: `account-service` with double-entry ledger, optimistic locking, OpenAPI
- [x] **Stage 2**: Keycloak, OAuth2 resource servers, API gateway
- [x] **Stage 3**: `transfer-service` with transactional outbox, Kafka saga, idempotent consumers, DLT
- [x] **Stage 4**: Redis idempotency keys, caching, rate limiting, distributed locks
- [x] **Stage 5**: SOAP `exchange-rate-service` (Spring Web Services, WSDL-first) and SOAP client
- [x] **Stage 6**: `notification-service`
- [x] **Stage 7**: Observability: Micrometer, Prometheus, Grafana, distributed tracing
- [x] **Stage 8**: Kubernetes manifests with Kustomize, probes, HPA, local `kind` cluster
- [ ] **Stage 9**: Design-decision notes and Postman collection

## Tech stack

Java 21 · Spring Boot 3.5 · Spring Cloud 2025.0 · Spring Web Services · Spring Kafka ·
Spring Data JPA / Redis · PostgreSQL 16 · Flyway · Apache Kafka 3.9 (KRaft) · Redis 7 · Keycloak ·
Micrometer · OpenTelemetry · Prometheus · Grafana · Tempo ·
JUnit 5 · Testcontainers · Gradle · Docker · Docker Compose · Kubernetes · Kustomize · kind
