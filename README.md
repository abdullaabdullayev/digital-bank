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

    gw --> account[account-service]
    gw --> transfer[transfer-service]
    gw --> notification[notification-service]

    transfer -- SOAP --> fx[exchange-rate-service]
    fx -.cache.-> redis
    transfer -.idempotency keys.-> redis

    transfer -- transfer.requested --> kafka{{Kafka}}
    kafka -- debit / credit commands --> account
    account -- transfer.completed / failed --> kafka
    kafka --> notification

    account --- adb[(account_db)]
    transfer --- tdb[(transfer_db)]
    notification --- ndb[(notification_db)]
```

| Service | Responsibility | Status |
|---|---|---|
| `common` | Money type, RFC 7807 error handling shared by all services | ✅ |
| [`account-service`](#account-service) | Customers, accounts, double-entry ledger, balances | ✅ |
| `gateway` | Routing, OAuth2 token relay, Redis rate limiting | ⏳ |
| `transfer-service` | Transfer API, outbox, Kafka saga, idempotency | ⏳ |
| `exchange-rate-service` | SOAP endpoint (WSDL-first) and CBAR rate import | ⏳ |
| `notification-service` | Kafka consumer, e-mail notifications, dead-letter replay | ⏳ |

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

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/customers` | Register a customer |
| `GET` | `/api/v1/customers/{id}` | Get a customer |
| `GET` | `/api/v1/customers/{id}/accounts` | List a customer's accounts |
| `POST` | `/api/v1/accounts` | Open an account |
| `GET` | `/api/v1/accounts/{id}` | Get an account |
| `GET` | `/api/v1/accounts/{id}/balance` | Current balance |
| `POST` | `/api/v1/accounts/{id}/deposits` | Deposit cash |
| `POST` | `/api/v1/accounts/{id}/withdrawals` | Withdraw cash |
| `POST` | `/api/v1/accounts/{id}/close` | Close an account (balance must be zero) |
| `GET` | `/api/v1/accounts/{id}/entries` | Statement, newest first, paged |

Errors use the shared problem format with codes such as `INSUFFICIENT_FUNDS` (422),
`NON_ZERO_BALANCE`, `ACCOUNT_NOT_ACTIVE`, `CONCURRENT_UPDATE` (409) and `UNSUPPORTED_CURRENCY` (400).

Code layout (`com.digitalbank.account`): `controller`, `service`, `repository`, `model` (JPA
entities), `dto`, `exception`, `iban`, `config`. The schema is owned by Flyway; Hibernate only
validates it.

Tests: domain unit tests, IBAN tests, and Testcontainers integration tests that run the whole API
against PostgreSQL, including 20 parallel withdrawals that must never overdraw the account and a
check that the ledger stays balanced.

## Getting started

Prerequisites: JDK 21 and Docker.

```bash
cp .env.example .env            # set the passwords
docker compose up -d            # PostgreSQL, Kafka (KRaft), Redis
docker compose --profile tools up -d   # optional: Kafka UI on http://localhost:8090
./gradlew build                 # compile and run all tests
./gradlew :account-service:bootRun   # API docs: http://localhost:8081/swagger-ui.html
```

PostgreSQL creates one database per service on first start (`account_db`, `transfer_db`,
`notification_db`, `keycloak_db`).

## Roadmap

- [x] **Stage 0**: Gradle multi-module skeleton, shared `common` module, Docker Compose infrastructure, CI
- [x] **Stage 1**: `account-service` with double-entry ledger, optimistic locking, OpenAPI
- [ ] **Stage 2**: Keycloak, OAuth2 resource servers, API gateway
- [ ] **Stage 3**: `transfer-service` with transactional outbox, Kafka saga, idempotent consumers, DLT
- [ ] **Stage 4**: Redis idempotency keys, caching, rate limiting, distributed locks
- [ ] **Stage 5**: SOAP `exchange-rate-service` (Spring Web Services, WSDL-first) and SOAP client
- [ ] **Stage 6**: `notification-service`
- [ ] **Stage 7**: Observability: Micrometer, Prometheus, Grafana, distributed tracing
- [ ] **Stage 8**: Kubernetes manifests with Kustomize, probes, HPA, local `kind` cluster
- [ ] **Stage 9**: Design-decision notes and Postman collection

## Tech stack

Java 21 · Spring Boot 3.5 · Spring Cloud 2025.0 · Spring Web Services · Spring Kafka ·
Spring Data JPA / Redis · PostgreSQL 16 · Flyway · Apache Kafka 3.9 (KRaft) · Redis 7 · Keycloak ·
JUnit 5 · Testcontainers · Gradle · Docker Compose · Kubernetes
