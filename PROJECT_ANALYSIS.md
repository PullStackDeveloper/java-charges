# Charges API — Code & Security Analysis

**Project:** `com.taller:charges` (Spring Boot 3.3.4, Java 17)
**Scope:** `src/main/java/com/taller/charges/*`, `pom.xml`, tests
**Date:** 2026-07-06

---

## 1. Executive summary

This is a small in-memory payments service exposing three endpoints:

| Method | Path | Purpose |
|--------|------|---------|
| `POST` | `/charges` | Create a charge (intended to be idempotent) |
| `GET`  | `/charges/{id}` | Fetch a charge by id |
| `GET`  | `/customers/search?email=` | Look up charges by customer email |

The code is clean and readable, but for a service that moves money it has **serious defects in three areas**: security, concurrency/correctness, and financial data modeling. The two symptoms called out in the README (duplicate charges, and a security flag) are both real and reproducible from the code, and there are several more.

**Highest-priority items:**

1. 🔴 **Hardcoded live payment secret** in source (`ChargesService.java:17`).
2. 🔴 **No authentication/authorization** on any endpoint — anyone can create charges and read other customers' data.
3. 🔴 **Idempotency race condition** → duplicate charges (the reported bug).
4. 🟠 **SQL injection** pattern in the customer search path.
5. 🟠 **Non-thread-safe storage** (`HashMap`/`ArrayList`) shared across request threads.
6. 🟠 **PII + card tokens written to logs.**
7. 🟠 **`double` used for money.**

---

## 2. Architecture & patterns

**Layering.** The app follows a conventional Spring layout: Controller → Service → Store, with a `PaymentProcessor` and `AuditLog` as collaborators. That separation is reasonable for the size.

```
ChargesController  ──▶ ChargesService ──▶ PaymentProcessor
      │                     │          ──▶ AuditLog
      └──▶ ChargeStore ◀────┘          ──▶ ChargeStore (persist)
```

**Records for DTOs/domain.** `Charge` and `ChargeRequest` are Java `record`s — good, immutable value carriers.

**What's off, pattern-wise:**

- **Field injection with `@Autowired`** (`ChargesController.java:12-13`, `ChargesService.java:20-22`). Prefer constructor injection: it makes dependencies explicit and `final`, fails fast if a bean is missing, and makes unit testing possible without a Spring context or reflection.
- **Multiple `@Service` classes packed into one file** (`PaymentProcessor` and `AuditLog` live inside `ChargesService.java:49-70`). Give each top-level bean its own file.
- **`java.util.logging` instead of SLF4J.** Spring Boot ships SLF4J + Logback; using `java.util.logging.Logger` directly fights the platform's logging config and formatting.
- **Timestamps as `String`** (`Charge.createdAt`). Use `Instant`/`OffsetDateTime` and let serialization format it — strings can't be compared or sorted correctly.
- **No global error handling.** There's no `@ControllerAdvice`/`@ExceptionHandler`, so unexpected failures fall through to Spring's default error page, which can leak stack traces and internal details.
- **Controller returns the domain entity directly** for search (`List<Charge>`), with no pagination and no response DTO — internal model changes become breaking API changes.

---

## 3. Security findings

| ID | Severity | Issue | Location |
|----|----------|-------|----------|
| SEC-1 | 🔴 Critical | Hardcoded live secret API key | `ChargesService.java:17` |
| SEC-2 | 🔴 Critical | No authentication/authorization on any endpoint | all controllers |
| SEC-3 | 🟠 High | SQL injection (string-concatenated query) | `ChargeStore.java:36` |
| SEC-4 | 🟠 High | Broken access control / IDOR + customer enumeration | `ChargesController.java:25-35` |
| SEC-5 | 🟠 High | Sensitive data (card token, PII, email) written to logs | `ChargesService.java:64`, `ChargeStore.java:37` |
| SEC-6 | 🟡 Medium | No input validation (negative amounts, currency, email) | `ChargeRequest`, controller |
| SEC-7 | 🟡 Medium | No rate limiting / abuse controls | all endpoints |
| SEC-8 | 🟢 Low | Default error responses; no security headers | app-wide |

### SEC-1 — Hardcoded live secret 🔴

```java
// ChargesService.java:16-18
// Stripe-style API key. Pulled from config at startup.
private static final String STRIPE_API_KEY =
        "sk_live_v21_TAL_...REDACTED...";   // full live key was committed here
```

An `sk_live_...` secret is committed in source. The comment even claims it's "pulled from config" — it isn't; it's a literal. Anyone with repo/artifact access (or who decompiles the jar) gets a live payment credential.

**Remediate:**
- Treat this key as **compromised now** — rotate/revoke it immediately.
- Move it to an environment variable or secret manager; inject via config:
  ```java
  @Value("${stripe.api-key}") private String stripeApiKey;   // from STRIPE_API_KEY env
  ```
- Add a secret scanner (gitleaks/trufflehog) to CI and a pre-commit hook.
- Scrub it from git history if this repo is shared.

### SEC-2 — No authentication or authorization 🔴

`pom.xml` has no `spring-boot-starter-security`, and none of the endpoints check identity. That means **anyone on the network can create charges, read arbitrary charges, and search customers**. For a payments API this is the most dangerous gap.

**Remediate:** add authentication (API key / OAuth2 / JWT), require an authenticated principal on every endpoint, and enforce that the caller may only act on their own resources. At minimum:
```xml
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-security</artifactId>
</dependency>
```
plus a `SecurityFilterChain` that denies by default.

### SEC-3 — SQL injection 🟠

```java
// ChargeStore.java:36
String query = "SELECT * FROM charges WHERE customer_email = '" + email + "'";
```

The query is built by string concatenation of untrusted input. Today it's only logged and the in-memory filter is safe — but the comment states *"the same string is what goes to the SQL adapter in production,"* so this is a live injection vector by design. Input like `x' OR '1'='1` dumps all rows; `'; DROP TABLE charges;--` is catastrophic.

**Remediate:** never concatenate input into SQL. Use parameterized queries / `PreparedStatement` / JPA:
```java
// JdbcTemplate example
jdbc.query("SELECT * FROM charges WHERE customer_email = ?", rowMapper, email);
```

### SEC-4 — Broken access control (IDOR) & enumeration 🟠

```java
// ChargesController.java:25-35
@GetMapping("/charges/{id}")            // returns ANY charge by id
@GetMapping("/customers/search")        // returns ALL charges for ANY email
```

- `GET /charges/{id}` returns any charge to any caller — an **IDOR**. Charge ids are partly random, but that's not access control.
- `GET /customers/search?email=` lets anyone dump another customer's charge history (PII: email, amounts, timestamps) and **enumerate customers**.

**Remediate:** require authentication (SEC-2) and scope every read to the authenticated owner. Support/admin access should go through a separate, authorized, audited path.

### SEC-5 — Sensitive data in logs 🟠

```java
// ChargesService.java:64-68 — logs the card token and email in plaintext
log.info(String.format("audit charge=%s amount=%s %s email=%s card=%s at=%s", ...));

// ChargeStore.java:37 — logs email inside the SQL string
log.info("running: " + query);
```

Card tokens and customer email are written to application logs. Even tokenized card references are sensitive (PCI scope), and email is PII. Logs are widely readable and often shipped to third-party aggregators.

**Remediate:** never log card data or PII. Log opaque ids only; mask/redact if a value must appear; keep an audit trail in a controlled, access-restricted store rather than app logs.

### SEC-6 — No input validation 🟡

`spring-boot-starter-validation` is on the classpath but unused. `ChargeRequest` has no constraints and the controller doesn't `@Valid`. Consequences:
- **`amount` can be negative or zero** (`double amount`) → a `-100.00` "charge" is accepted.
- `currency` is a free-form string (no ISO-4217 check).
- `customerEmail` isn't validated as an email.
- `cardToken` may be null/blank.

**Remediate:**
```java
public record ChargeRequest(
    @NotBlank String idempotencyKey,
    @NotNull @DecimalMin("0.01") BigDecimal amount,
    @NotBlank @Pattern(regexp="[A-Z]{3}") String currency,
    @NotBlank @Email String customerEmail,
    @NotBlank String cardToken) {}
```
and `createCharge(@Valid @RequestBody ChargeRequest req)`.

### SEC-7 — No rate limiting 🟡
No throttling on any endpoint enables brute force, enumeration, and card-testing/DoS. Add rate limiting (gateway, filter, or bucket4j) keyed by principal/IP.

### SEC-8 — Error handling & headers 🟢
No `@ControllerAdvice` means default error output can leak internals. No security headers (HSTS, `X-Content-Type-Options`, etc.). Add a global exception handler returning sanitized problem responses, and configure security headers.

---

## 4. Correctness & concurrency bugs

| ID | Severity | Issue | Location |
|----|----------|-------|----------|
| BUG-1 | 🔴 Critical | Idempotency race → duplicate charges | `ChargesService.java:24-41` |
| BUG-2 | 🟠 High | Non-thread-safe `HashMap`/`ArrayList` in singleton store | `ChargeStore.java:16-18` |
| BUG-3 | 🟠 High | Charge executed before idempotency key persisted | `ChargesService.java:32-35` |
| BUG-4 | 🟡 Medium | `double` used for monetary amounts | `Charge`, `ChargeRequest` |
| BUG-5 | 🟡 Medium | `@Transactional` is a no-op (self-invocation, no tx manager) | `ChargesService.java:43-46` |
| BUG-6 | 🟢 Low | Idempotency doesn't verify request matches stored key | `ChargesService.java:26-29` |

### BUG-1 — Idempotency race condition (the "duplicate charges" bug) 🔴

```java
// ChargesService.java:24-41
Charge existing = store.findByKey(req.idempotencyKey());  // (1) check
if (existing != null) return existing;
Charge charge = processor.charge(req);                    // (2) act  (250ms!)
persist(req.idempotencyKey(), charge);                    // (3) store key
```

This is **check-then-act with no atomicity or locking**. Two concurrent requests carrying the same `idempotencyKey` both pass step (1) (nothing stored yet), both call `processor.charge()` at step (2), and the customer is charged **twice**. The simulated 250 ms processor latency (`ChargesService.java:53`) makes the window large and the bug easy to hit — exactly the "duplicate charges for the same purchase" report.

**Remediate:** make claim-the-key atomic *before* charging.
- In-memory: reserve the key with `ConcurrentHashMap.putIfAbsent` (or per-key lock) before calling the processor; if the key is already claimed, wait for / return the winner's result.
- Real system: a unique DB constraint on `idempotency_key` (insert a "pending" row first, catch the duplicate-key violation), or a distributed lock. Also pass the idempotency key through to the payment processor so it dedupes on its side.

### BUG-2 — Non-thread-safe storage 🟠

```java
// ChargeStore.java:16-18  (bean is a singleton, hit by many request threads)
private final Map<String, Charge> byKey = new HashMap<>();
private final Map<String, Charge> byId  = new HashMap<>();
private final List<Charge> all          = new ArrayList<>();
```

`HashMap`/`ArrayList` are not thread-safe. Concurrent `save()` calls can lose writes, and concurrent resize of a `HashMap` can corrupt it (historically even infinite-loop/CPU spin). `findByEmail` iterates `all` while another thread mutates it → `ConcurrentModificationException`.

**Remediate:** use `ConcurrentHashMap` and a concurrent list (e.g. `CopyOnWriteArrayList`, or derive the list from the map). Longer term this belongs in a real datastore.

### BUG-3 — Charge before persist 🟠
Even single-threaded, the money moves at step (2) but the idempotency key isn't recorded until step (3). If `persist` fails (or the process dies) between them, the charge succeeded with **no idempotency record**, so a retry charges again. Reserve/persist the key first, then charge, then finalize.

### BUG-4 — `double` for money 🟡

```java
double amount;   // Charge.java:4, ChargeRequest.java:4
```

Binary floating point can't represent decimal currency exactly (`0.1 + 0.2 != 0.3`), causing rounding drift and reconciliation errors. Use `BigDecimal` (or integer minor units, e.g. cents as `long`) end-to-end, and validate scale/precision.

### BUG-5 — `@Transactional` does nothing here 🟡

```java
// ChargesService.java:35 calls this.persist(...) internally
@Transactional
public void persist(String key, Charge charge) { store.save(key, charge); }
```

Two problems: (a) `persist` is called from `createCharge` **within the same bean**, so Spring's proxy is bypassed and the annotation never triggers; (b) there's no real transaction manager over an in-memory `HashMap`, so there's nothing to commit/roll back. It gives a false sense of atomicity. Remove it or back the store with a real transactional resource and invoke through the proxy.

### BUG-6 — Idempotency key not bound to request 🟢
`findByKey` returns the stored charge for a key regardless of whether the new request body matches. Reusing a key with a *different* amount silently returns the old charge. Best practice: store a hash of the request with the key and reject mismatched reuse with `409 Conflict`.

### Note on the "fire and forget" audit
`ChargesService.java:37-38` comments *"fire and forget so we don't slow down the response,"* but `audit.logCharge(...)` is a **plain synchronous call** on the request thread — it does slow the response, and an audit failure would propagate. Either make it genuinely async (`@Async`/queue) or fix the misleading comment.

---

## 5. Testing gaps

`ChargesControllerTest` covers only two happy/near-happy paths and its own Javadoc admits *"That doesn't mean the service is correct."* Missing:

- **Concurrency test** for BUG-1 (fire N parallel POSTs with the same idempotency key, assert exactly one charge).
- Idempotent replay returns the same charge (same key, sequential).
- Validation cases: negative/zero amount, bad currency, malformed email, null card token.
- Access-control tests once auth exists.
- `GET /charges/{id}` not-found (404) and search-by-email behavior.

---

## 6. Prioritized remediation roadmap

**Now (stop the bleeding):**
1. Rotate the leaked key; remove it from source and history (SEC-1).
2. Fix the idempotency race so charges can't duplicate (BUG-1).
3. Add authentication + owner-scoped authorization (SEC-2, SEC-4).

**Next:**
4. Parameterize the customer-search query (SEC-3).
5. Make storage thread-safe (BUG-2); reserve idempotency key before charging (BUG-3).
6. Stop logging card tokens/PII (SEC-5).
7. Add input validation with `@Valid` (SEC-6); switch money to `BigDecimal` (BUG-4).

**Then (hardening & hygiene):**
8. Rate limiting (SEC-7), global exception handling + security headers (SEC-8).
9. Constructor injection; split beans into their own files; SLF4J logging; `Instant` timestamps; fix/implement async audit; remove dead `@Transactional` (BUG-5).
10. Expand tests, especially concurrency and validation.

---

## 7. What's good

- Clean, readable, idiomatic code; sensible layering for the size.
- Immutable `record` DTOs.
- Idempotency, auditing, and validation were all *intended* — the scaffolding is there, it just needs to be made correct and safe.
- Tests exist and run.
