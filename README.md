# Discount Rule Validator
[![CI](https://github.com/bhavyasrivootla/discount-rule-validator/actions/workflows/ci.yml/badge.svg)](https://github.com/bhavyasrivootla/discount-rule-validator/actions/workflows/ci.yml)
REST backend in **Core Java 17 + MySQL** (plain JDBC, JDK built-in HTTP server, hand-written JSON — the only
dependency is the MySQL JDBC driver). It validates one or more coupon codes against a user's cart, enforces all
promotion rules, calculates the discount and records redemptions.

## 1. Prerequisites
| Tool | Version |
|------|---------|
| JDK | 17 or newer |
| Maven | 3.8+ (`mvn -v`) |
| MySQL | 8.x running on localhost:3306 |

VS Code: install the **Extension Pack for Java** (and optionally **REST Client** to use `requests.http`).

## 2. Configure the database
Edit `src/main/resources/application.properties` (or set env vars `DB_URL`, `DB_USER`, `DB_PASSWORD`, `SERVER_PORT`):

```
db.url=jdbc:mysql://localhost:3306/discount_db?createDatabaseIfNotExist=true&...
db.user=root
db.password=root        <-- put YOUR MySQL password here
```
The database `discount_db`, all tables and sample coupons are created automatically on first start.
(The same SQL is in `sql/schema.sql` and `sql/seed.sql` if you prefer to run it manually.)

## 3. Run
```
mvn compile exec:java
```
or in VS Code: open the folder, **Run and Debug → "Run Discount Rule Validator"** (or open `Main.java` → Run).

Server starts on `http://localhost:8081` (or your configured port). **Open that address in a browser to use the web page.** The REST API lives under `/api/...`.
`java -jar target/discount-rule-validator.jar`.

Open `requests.http` in VS Code and click **Send Request** to try every endpoint.

## 4. Run the tests
```
mvn test
```
* `DiscountEngineTest` / `JsonTest` - pure logic, no database needed.
* `RedemptionConcurrencyTest` - fires 8-12 simultaneous requests at a real MySQL (separate database
  `discount_test`) and proves that per-user limits, global limits and duplicate orders hold under concurrency.
  Set your password first: `$env:DB_PASSWORD="your-password"; mvn test`. If MySQL is unreachable these tests skip.

## 5. API

| Method | Path | Purpose |
|--------|------|---------|
| POST | `/api/coupons/validate` | Dry run: check eligibility + compute discount, saves nothing |
| POST | `/api/coupons/apply` | Same checks, then records redemptions atomically (needs `orderId`) |
| GET / POST | `/api/coupons` | List / create coupon rules |
| GET / DELETE | `/api/coupons/{code}` | Read / deactivate a coupon |
| GET | `/api/users/{userId}/redemptions` | Redemption history |
| GET | `/health` | Liveness |

### Request (validate / apply)
```json
{
  "userId": "user-1",
  "orderId": "ORDER-1001",
  "items": [ { "productId": "p1", "name": "Shoes", "price": 500, "quantity": 2 } ],
  "subtotal": 1000,
  "couponCodes": ["FLAT200", "LOYAL100"]
}
```
`subtotal` is optional (computed from items); if sent it must match the items (±0.01). `orderId` is only for `/apply`.

### Response
```json
{
  "userId": "user-1",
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
Rejected coupons come back with `valid:false` and a `reasonCode`:
`COUPON_NOT_FOUND`, `COUPON_INACTIVE`, `COUPON_NOT_YET_VALID`, `COUPON_EXPIRED`, `MIN_ORDER_NOT_MET`,
`USER_LIMIT_REACHED`, `GLOBAL_LIMIT_REACHED`, `COMBINATION_NOT_ALLOWED`, `DUPLICATE_CODE_IN_REQUEST`.

Errors: `{"error":{"code":"...","message":"..."}}` with HTTP 400 (bad input), 404, 405, 409
(`ORDER_ALREADY_REDEEMED`, `COUPON_ALREADY_EXISTS`) or 500.

## 6. Business rules
Coupons are evaluated **in the order submitted**:
1. exists and `active`
2. inside the validity window (`valid_from` ≤ now ≤ `valid_to`)
3. cart subtotal ≥ `min_order_amount` (checked on the original subtotal)
4. per-user limit: user's past redemptions (from `redemptions`) < `per_user_limit`
5. optional global limit (`total_usage_limit`)
6. **combination rules** against coupons already accepted in the request: both must be `stackable`, and neither may
   list the other in `incompatibleWith`. A non-stackable coupon therefore applies exclusively; the first valid
   coupon wins and later conflicting ones are rejected with `COMBINATION_NOT_ALLOWED`.

**Calculation:** `PERCENT` = percent of the amount still payable, capped by `max_discount_amount`; `FLAT` = fixed
amount. Stacked coupons are applied sequentially (the 2nd works on the amount left after the 1st). Total discount
never exceeds the subtotal. Money is `BigDecimal`, rounded HALF_UP to 2 decimals.

**Duplicate / concurrent redemption protection** (`/apply`): runs in one transaction; coupon rows are locked with
`SELECT ... FOR UPDATE` *before* usage counts are read, so parallel checkouts can't exceed a limit (tested: 8
simultaneous requests for a 1-per-user coupon → exactly 1 redemption). An `orderId` can redeem only once
(`UNIQUE(order_id, coupon_id)` + explicit check → `409`).

## 7. Database schema
* `coupons` – rule configuration (type, value, cap, min order, window, limits, stackable, active)
* `coupon_incompatibilities` – pairs of coupons that can never be combined (symmetric)
* `redemptions` – history: coupon, user, order, discount, subtotal, timestamp

## 8. Sample coupons (seeded)
| Code | Rule | Stackable |
|------|------|-----------|
| WELCOME10 | 10% (max 100), min 500, 1/user | no |
| FLAT200 | flat 200, min 1500, 3/user | yes (but incompatible with EXTRA5) |
| LOYAL100 | flat 100, 2/user | yes |
| EXTRA5 | 5%, 5/user | yes |
| BIGSALE30 | 30% (max 500), min 2000, 1/user, 100 total | no |
| SUMMER25 | expired – demonstrates `COUPON_EXPIRED` | yes |

## 9. Project layout
```
src/main/java/com/discountvalidator
  Main.java                 entry point
  http/   ApiServer, Requests        REST routing + input validation
  service/ CouponService, DiscountEngine   transactions + pure rule engine
  db/     Database, CouponDao, RedemptionDao   JDBC
  model/  records + ApiException
  util/   Json               minimal JSON parser/writer
src/main/resources          application.properties, schema.sql, seed.sql
src/test/java               DiscountEngineSelfTest (no framework)
```

## Troubleshooting
* `Access denied for user 'root'` → wrong password in `application.properties`.
* `Communications link failure` → MySQL isn't running / wrong port.
* `Address already in use` → change `server.port` or `SERVER_PORT`.

## Run with Docker

Requires Docker Desktop.

    docker compose up --build

Then open http://localhost:8081.
MySQL starts automatically and loads `sql/schema.sql` and `sql/seed.sql`.

To reset the database: `docker compose down -v`

## Concurrency safety

`RedemptionConcurrencyTest` fires many checkouts at the same moment against a real MySQL
and asserts that usage limits are never exceeded:

- 8 parallel orders by one user on a 1-per-user coupon -> exactly 1 redemption
- 12 users on a coupon with total limit 3 -> exactly 3 redemptions
- the same order submitted 6 times at once -> exactly 1 redemption

This works because coupon rows are locked with `SELECT ... FOR UPDATE` inside one transaction,
and a UNIQUE key on the order guarantees idempotency.

Run it against the Docker database:

    docker compose up -d db
    $env:TEST_DB_URL = "jdbc:mysql://localhost:3307/discount_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
    $env:TEST_DB_PASSWORD = "root123"
    mvn test -Dtest=RedemptionConcurrencyTest

## Tech stack

Java 17, Spring Boot 3.5 (REST API), MySQL 8 (plain JDBC with row-level locking), JUnit 5, Docker Compose.
