# Discount Rule Validator

[![CI](https://github.com/bhavyasrivootla/discount-rule-validator/actions/workflows/ci.yml/badge.svg)](https://github.com/bhavyasrivootla/discount-rule-validator/actions/workflows/ci.yml)

REST backend in **Java 17, Spring Boot and MySQL** (plain JDBC). It validates one or more coupon codes
against a user's cart, enforces all promotion rules, resolves stacking conflicts, calculates the discount,
records redemptions safely under concurrency, and keeps an audit trail of every checkout decision.

## Features

- **Pluggable rule engine:** each check is its own class behind a `DiscountRule` interface (Strategy pattern),
  and combination checks use a `CombinationRule` interface. A new rule is one new class.
- **Clear rejection reasons:** every rejected coupon returns a reason code and a message.
- **Two evaluation modes:** `FIRST_VALID` applies coupons in the order given; `BEST` searches the
  combinations and returns the one with the biggest discount.
- **Concurrency-safe redemption:** row locks (`SELECT ... FOR UPDATE`) in one transaction, plus unique keys.
- **Audit trail:** every apply attempt is saved with the accepted and rejected coupons and their reasons.
- **Dry run:** `validate` previews a discount and saves nothing.
- **Docker, Swagger and CI:** one-command startup, interactive API docs, tests on every push.

## Architecture

```mermaid
flowchart LR
    Client[Browser / Swagger / curl] --> Controller[CouponController<br/>Spring Boot REST]
    Controller --> Service[CouponService<br/>transactions]
    Service --> Engine[DiscountEngine<br/>rule classes]
    Service --> DAOs[Coupon / Redemption / Audit DAOs]
    DAOs --> MySQL[(MySQL)]
```

## 1. Run with Docker (recommended)

Requires Docker Desktop.

    docker compose up --build

Then open:

- App: http://localhost:8081
- API documentation (Swagger): http://localhost:8081/swagger-ui.html

MySQL starts automatically and loads `sql/schema.sql` and `sql/seed.sql`.
To reset the database: `docker compose down -v`

## 2. Run without Docker

Requires JDK 17+, Maven 3.8+ and MySQL 8 on localhost:3306.

Settings live in `src/main/resources/application.properties`, and can be overridden with the environment
variables `DB_URL`, `DB_USER`, `DB_PASSWORD` and `SERVER_PORT`. The database, tables and sample coupons
are created automatically on first start.

    $env:DB_PASSWORD = "your-mysql-password"
    mvn spring-boot:run

Or build and run the jar: `mvn package` then `java -jar target/discount-rule-validator.jar`.
Open `requests.http` in VS Code (REST Client extension) to try every endpoint.

## 3. API

| Method | Path | Purpose |
|--------|------|---------|
| POST | `/api/coupons/validate` | Dry run: check eligibility and compute the discount, saves nothing |
| POST | `/api/coupons/apply` | Same checks, then records redemptions and the audit row atomically (needs `orderId`) |
| GET | `/api/audit/{orderId}` | Audit record of an order: totals, accepted and rejected coupons with reasons |
| GET / POST | `/api/coupons` | List / create coupon rules |
| GET / DELETE | `/api/coupons/{code}` | Read / deactivate a coupon (history is kept) |
| GET | `/api/users/{userId}/redemptions` | Redemption history |
| GET | `/health` | Liveness |

### Request (validate / apply)
```json
{
  "userId": "user-1",
  "orderId": "ORDER-1001",
  "items": [ { "productId": "p1", "name": "Shoes", "price": 500, "quantity": 2 } ],
  "couponCodes": ["FLAT200", "LOYAL100"],
  "mode": "FIRST_VALID"
}
```
`subtotal` is optional (computed from items); if sent it must match the items (within 0.01).
`orderId` is only needed for `/apply`. `mode` is `FIRST_VALID` (default) or `BEST`.

### Response
```json
{
  "userId": "user-1",
  "mode": "FIRST_VALID",
  "subtotal": 2000.00,
  "totalDiscount": 300.00,
  "finalAmount": 1700.00,
  "allCouponsValid": true,
  "coupons": [
    { "code": "FLAT200",  "valid": true, "discount": 200.00, "reasonCode": "OK", "message": "Coupon applied" },
    { "code": "LOYAL100", "valid": true, "discount": 100.00, "reasonCode": "OK", "message": "Coupon applied" }
  ]
}
```
`/apply` also returns `orderId` and `redeemed`.

Rejected coupons come back with `valid:false` and a `reasonCode`:
`COUPON_NOT_FOUND`, `COUPON_INACTIVE`, `COUPON_NOT_YET_VALID`, `COUPON_EXPIRED`, `MIN_ORDER_NOT_MET`,
`USER_LIMIT_REACHED`, `GLOBAL_LIMIT_REACHED`, `COMBINATION_NOT_ALLOWED`, `DUPLICATE_CODE_IN_REQUEST`,
and in `BEST` mode `NOT_IN_BEST_COMBINATION`.

Errors: `{"error":{"code":"...","message":"..."}}` with HTTP 400 (bad input), 404, 405, 409
(`ORDER_ALREADY_REDEEMED`, `COUPON_ALREADY_EXISTS`) or 500.

## 4. Business rules

Each rule is a class in the `rules` package. Coupons are evaluated **in the order submitted**:
1. exists and is `active` (`ActiveRule`)
2. inside the validity window (`ValidityWindowRule`)
3. cart subtotal >= `min_order_amount`, checked on the original subtotal (`MinOrderAmountRule`)
4. per-user limit: the user's past redemptions < `per_user_limit` (`PerUserLimitRule`)
5. optional global limit `total_usage_limit` (`GlobalUsageLimitRule`)
6. **combination rules** against coupons already accepted in the request: both must be `stackable`
   (`StackableRule`), and neither may list the other as incompatible (`IncompatibleCouponRule`).
   A non-stackable coupon therefore applies exclusively.

**Calculation:** `PERCENT` is a percentage of the amount still payable, capped by `max_discount_amount`;
`FLAT` is a fixed amount. Stacked coupons apply sequentially (the 2nd works on what is left after the 1st).
The total discount never exceeds the subtotal. Money is `BigDecimal`, rounded HALF_UP to 2 decimals.

**Duplicate and concurrent redemption protection** (`/apply`): one transaction; coupon rows are locked with
`SELECT ... FOR UPDATE` *before* usage counts are read, so parallel checkouts cannot exceed a limit.
An `orderId` can redeem only once (`UNIQUE(order_id, coupon_id)` plus an explicit check, returning `409`).

**Audit trail:** the audit row is written in the same transaction as the redemptions, so a decision and
its record cannot disagree. Rejected-only attempts are recorded too.

## 5. Tests

    mvn test

54 tests:
* `DiscountRulesTest`: one focused test group per rule class
* `DiscountEngineTest` / `DiscountEngineBestTest`: engine logic and best-combination search
* `JsonTest`: the request-body JSON parser
* `RedemptionConcurrencyTest`: fires 8 to 12 simultaneous requests at a real MySQL and proves that per-user
  limits, global limits and duplicate orders hold (for example 12 users on a coupon with total limit 3
  produce exactly 3 redemptions)
* `AuditTrailTest`: accepted and rejected coupons are recorded with their reasons

Database tests use a separate `discount_test` database and are skipped if MySQL is unreachable. To run them
against the Docker database:

    docker compose up -d db
    $env:TEST_DB_URL = "jdbc:mysql://localhost:3307/discount_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
    $env:TEST_DB_PASSWORD = "root123"
    mvn test

GitHub Actions runs the same tests, with a MySQL service, on every push and pull request.

## 6. Database schema
* `coupons`: rule configuration (type, value, cap, min order, window, limits, stackable, active)
* `coupon_incompatibilities`: pairs of coupons that can never be combined (symmetric)
* `redemptions`: usage history (coupon, user, order, discount, subtotal, timestamp)
* `decision_audit`: one row per apply attempt (user, order, codes, totals, per-coupon decisions as JSON)

## 7. Sample coupons (seeded)
| Code | Rule | Stackable |
|------|------|-----------|
| WELCOME10 | 10% (max 100), min 500, 1/user | no |
| FLAT200 | flat 200, min 1500, 3/user | yes (but incompatible with EXTRA5) |
| LOYAL100 | flat 100, 2/user | yes |
| EXTRA5 | 5%, 5/user | yes (but incompatible with FLAT200) |
| BIGSALE30 | 30% (max 500), min 2000, 1/user, 100 total | no |
| SUMMER25 | expired, demonstrates `COUPON_EXPIRED` | yes |

## 8. Project layout
```
src/main/java/com/discountvalidator
  Main.java                          Spring Boot entry point
  config/  AppConfig, OpenApiConfig  wiring and Swagger title
  http/    CouponController, ApiExceptionHandler, Requests   REST layer and input validation
  service/ CouponService, DiscountEngine   transactions and the rule engine
  rules/   one class per rule        DiscountRule, CombinationRule and their implementations
  db/      Database, CouponDao, RedemptionDao, AuditDao   plain JDBC
  model/   records and ApiException
  util/    Json                      minimal JSON parser/writer for request bodies
src/main/resources                   application.properties, schema.sql, seed.sql, static/index.html
src/test/java                        rule, engine, JSON, concurrency and audit tests
```

## 9. Design decisions
- **Rules as classes (Strategy pattern):** new promotions need no change to existing code.
- **Plain JDBC with row locks:** keeps the locking visible and testable.
- **Audit row in the redemption transaction:** the record and the decision stay consistent.
- **Soft delete for coupons:** deactivating keeps the history that limits and audits depend on.

## Troubleshooting
* `Access denied for user 'root'` -> wrong password (set `DB_PASSWORD`, or use Docker).
* `Communications link failure` -> MySQL isn't running or the port is wrong. With Docker, the app must use host `db`.
* `Address already in use` -> change `SERVER_PORT`.
* Docker error `cannot find the file specified` -> start Docker Desktop first.

## Tech stack

Java 17, Spring Boot 3.5, MySQL 8, plain JDBC, JUnit 5, Docker Compose, GitHub Actions, springdoc (Swagger UI).