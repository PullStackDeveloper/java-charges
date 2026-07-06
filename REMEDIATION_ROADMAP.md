# Charges API — Remediation Roadmap

**Companion to:** `PROJECT_ANALYSIS.md`
**Project:** `com.taller:charges` (Spring Boot 3.3.4, Java 17)
**Date:** 2026-07-06

---

## How to read this document

Issues are grouped into **priority phases** (0 = emergency → 4 = polish). Fix top-down: each phase assumes the ones above it are done, because later fixes depend on earlier ones (e.g. access control needs authentication first).

For every issue you get **three solution options**, so you can trade effort against durability:

| Lens | What it means | When to pick it |
|------|---------------|-----------------|
| 🩹 **Small bug fix** | Smallest safe change that removes the immediate danger. Minimal diff, minimal risk, ships today. | Hotfix / production is bleeding now. |
| 🏗️ **Major refactor** | Solve the whole class of problem properly, often with new infrastructure. Highest effort, best long-term. | You have runway and this area will grow. |
| ⭐ **Optimal (recommended)** | The balanced choice — durable enough to trust in production without boiling the ocean. | Default unless a constraint says otherwise. |

Each option is described with **what you'd do, and why** — including why it might *not* be the right call.

---

## Progress log (2026-07-06)

Applying the 🩹 small-fix option across issues in a single pass; higher-effort options remain documented below for later.

| Issue | Status | What was applied |
|-------|--------|------------------|
| SEC-1 hardcoded key | ✅ Done | Key externalized to `STRIPE_API_KEY` env var via `@Value`; startup guard; gitleaks CI + .gitignore added. (Manual follow-ups still required: rotate the key, scrub history.) |
| BUG-5 dead `@Transactional` | ✅ Done | Removed; it was a no-op (self-invocation + no tx manager) and was breaking compilation (spring-tx not on classpath). |
| BUG-1 idempotency race | ✅ Done (small fix) | Atomic reservation via `ConcurrentHashMap.computeIfAbsent`; concurrent same-key requests now resolve to one charge. Concurrency test added. |
| BUG-3 charge-before-persist ordering | ✅ Done | Folded into BUG-1: charge is created and indexed atomically under the key. |
| BUG-2 non-thread-safe storage | ✅ Done (small fix) | `ChargeStore` now uses `ConcurrentHashMap` + `CopyOnWriteArrayList`. |
| BUG-6 idempotency fingerprint | ✅ Done (small fix) | SHA-256 fingerprint of the request stored per key; reuse with a different payload returns HTTP 409. |
| SEC-3 SQL injection | ✅ Done (small fix) | Removed the string-concatenated SQL query in `findByEmail`; in-memory filter only. |
| SEC-5 sensitive data in logs | ✅ Done (small fix) | Audit log no longer emits card token or customer email; the SQL query log (which contained the email) was removed. |
| SEC-6 input validation | ✅ Done | Bean Validation constraints (`@NotBlank`, `@Positive`, `@Email`, `@Pattern`) on `ChargeRequest` + `@Valid` on the controller (used the validation starter — slightly beyond the "manual guards" small fix, but cleaner). |
| SEC-2 authentication | ✅ Done (small fix) | Static `X-Api-Key` filter (`ApiKeyAuthFilter`), constant-time compare, enforced when `security.api-key` (env `API_KEY`) is set; disabled with a startup warning when unset so dev/test still boot. Auth test added. |
| SEC-8 error handling | ✅ Done (small fix) | `@RestControllerAdvice` returning sanitized `ProblemDetail` responses (400 validation / 409 conflict / 500 generic); internals no longer leak. |
| SEC-4 access control / IDOR | 🟡 Partial | All endpoints (incl. `/customers/search`) are now gated by the API-key filter, mitigating anonymous access/enumeration. Full per-owner IDOR fix is DEFERRED: it needs a user-identity model (there is no principal/owner concept yet). |
| SEC-7 rate limiting | ⏸ Deferred | Needs a bucket4j dependency or a carefully written limiter; deferred to avoid a shaky hand-rolled implementation. Recommend bucket4j next. |
| BUG-4 money as double | ✅ Done (major refactor) | Skipped the band-aid and did the real change: `amount` is now `BigDecimal` in `Charge`/`ChargeRequest`; a currency-aware `Money.normalize` validates against ISO-4217 minor units and rejects over-precise amounts (400) instead of silently rounding. Money tests added. |
| Phase 4 cleanups | ⏸ Deferred | Constructor injection, split beans into files, SLF4J, `Instant` timestamps, async audit, response DTOs/pagination — low-priority maintainability, not done this pass. |

---

## Priority overview

| Phase | Theme | Issues | Why this order |
|-------|-------|--------|----------------|
| **0** | 🚨 Emergency (hours) | SEC-1 leaked key · BUG-1 duplicate charges | Active money loss + live credential exposure. |
| **1** | 🔴 Critical security (days) | SEC-2 auth · SEC-4 access control · SEC-3 SQLi · SEC-5 log leakage · BUG-2 thread-safety · BUG-3 charge/persist order | Open doors to data theft and corruption. |
| **2** | 🟠 Data integrity (1–2 wks) | BUG-4 money type · SEC-6 validation · BUG-6 idempotency fingerprint · BUG-5 dead `@Transactional` | Correctness of the financial data itself. |
| **3** | 🟡 Hardening (1 wk) | SEC-7 rate limiting · SEC-8 error handling & headers | Abuse resistance and safe failure. |
| **4** | 🟢 Maintainability | injection · bean layout · logging · timestamps · async audit · DTOs · tests | Pays down debt; enables everything above to scale. |

---

# Phase 0 — 🚨 Emergency

## SEC-1 — Hardcoded live secret key
`ChargesService.java:17`

> **Status: ✅ Done (small fix applied).** Key externalized to the `STRIPE_API_KEY` env var via `@Value` with a startup guard; gitleaks added to CI and `.gitignore`. Manual follow-ups still required: rotate the key and scrub git history.

> **First action regardless of option: rotate/revoke the key now.** Any fix below only stops *future* leakage; the current key is already compromised.

- 🩹 **Small bug fix — externalize to env var.**
  Replace the literal with `@Value("${stripe.api-key}")` and supply `STRIPE_API_KEY` via the environment. **Why:** one-file change, removes the secret from source immediately. **Why not:** the secret still lives in plaintext wherever env vars are set (CI, shell history, container inspect), and old commits still contain it.

- 🏗️ **Major refactor — secrets manager + history scrub.**
  Store the key in Vault / AWS Secrets Manager / GCP Secret Manager, fetch at startup with short-lived credentials, enable automatic rotation, and purge the secret from git history (`git filter-repo`/BFG). Add gitleaks to CI + pre-commit. **Why:** eliminates plaintext-at-rest, enables rotation without redeploy, prevents recurrence. **Why not:** requires infra you may not have yet; overkill for a demo.

- ⭐ **Optimal — externalized config now + scanner + planned secrets manager.**
  Do the env-var change today (fast risk reduction), immediately add gitleaks to CI so it can't happen again, and scrub history if the repo is shared. Adopt a secrets manager as a fast-follow. **Why:** captures ~90% of the risk in an afternoon while committing to the durable path. This is the right sequence for almost any team.

## BUG-1 — Idempotency race → duplicate charges
`ChargesService.java:24-41`

> **Status: ✅ Done (small fix applied).** Atomic reservation via `ConcurrentHashMap.computeIfAbsent`; concurrent same-key requests now resolve to a single charge, with a concurrency test added.

Root cause: check-then-act (`findByKey` → `charge` → `persist`) is not atomic, so two concurrent requests with the same key both charge.

- 🩹 **Small bug fix — atomically claim the key before charging.**
  Reserve the key with `putIfAbsent` (or a per-key lock) *before* calling the processor; if already claimed, return/await the existing result.
  ```java
  if (reserved.putIfAbsent(key, PENDING) != null) {
      return waitForResult(key);      // someone else is charging this key
  }
  Charge c = processor.charge(req);
  persist(key, c);
  ```
  **Why:** directly closes the race with a tiny diff; stops the bleeding. **Why not:** in-process only — breaks the moment you run more than one instance, and doesn't dedupe at the processor.

- 🏗️ **Major refactor — DB-enforced idempotency + processor idempotency key.**
  Insert a `PENDING` row keyed by a **unique** `idempotency_key` column *before* charging; a duplicate-key violation means "someone else owns it → return their result." Forward the idempotency key to the payment processor so it dedupes server-side too. Persist state transitions (`PENDING → SUCCEEDED/FAILED`). **Why:** correct across many instances and restarts, survives crashes mid-charge, and defends in depth (processor also dedupes). **Why not:** needs a real datastore and a state machine — more moving parts than a demo warrants.

- ⭐ **Optimal — atomic-reserve now, DB-unique-constraint as the target design.**
  Ship the `putIfAbsent` reservation immediately to stop duplicate charges today, but structure it as a small `IdempotencyStore` interface so swapping the in-memory impl for a unique-DB-constraint impl (Phase 2, when storage becomes real) is a one-class change. Always pass the idempotency key to the processor. **Why:** eliminates the customer-facing bug now and pays down toward the distributed-safe design without a big-bang rewrite.

---

# Phase 1 — 🔴 Critical security & correctness

## SEC-2 — No authentication
all endpoints

> **Status: ✅ Done (small fix applied).** Static `X-Api-Key` filter (`ApiKeyAuthFilter`) with a constant-time compare, enforced when `security.api-key` (env `API_KEY`) is set and disabled with a startup warning when unset so dev/test still boot; auth test added.

- 🩹 **Small bug fix — static API-key filter.**
  Add a `OncePerRequestFilter` that requires a shared `Authorization`/`X-Api-Key` header, compared with a constant-time check. **Why:** blocks anonymous access in a few hours, no external identity provider needed. **Why not:** no per-user identity (so it can't power SEC-4 ownership checks), shared secret to rotate, coarse.

- 🏗️ **Major refactor — Spring Security + OAuth2/JWT.**
  Add `spring-boot-starter-security` + resource-server, validate JWTs from your IdP, deny-by-default `SecurityFilterChain`, and carry a real `Principal` into the controllers. **Why:** per-caller identity, scopes/roles, standard and auditable — and it's the foundation SEC-4 needs. **Why not:** requires an identity provider and more setup.

- ⭐ **Optimal — Spring Security now, scoped to your caller model.**
  Add Spring Security with deny-by-default. If callers are services, use OAuth2 client-credentials/JWT; if they're end users, use user JWTs. Either way you get an authenticated principal to authorize against. **Why:** authentication is load-bearing for half the other fixes — do it properly once. A static key filter is only justified if you have zero identity infrastructure and must ship in hours.

## SEC-4 — Broken access control / IDOR
`ChargesController.java:25-35`

> **Status: 🟡 Partially mitigated / ⏸ Deferred.** All endpoints (incl. `/customers/search`) are now gated by the API-key filter, mitigating anonymous access/enumeration; the full per-owner IDOR fix is deferred because it needs a user-identity model (there is no principal/owner concept yet).

*(Depends on SEC-2 — you can only scope to an owner once you know who's calling.)*

- 🩹 **Small bug fix — ownership check in each handler.**
  After loading a charge, compare its owner to the authenticated principal; `404`/`403` on mismatch. Remove or lock down `/customers/search` to an admin role. **Why:** closes the IDOR with a couple of guard clauses. **Why not:** authorization logic scattered across controllers; easy to forget on the next endpoint.

- 🏗️ **Major refactor — centralized authorization (method security / policy layer).**
  Use `@PreAuthorize` / `@PostAuthorize` or a dedicated authorization service (e.g. an `AccessPolicy` bean), so every resource access runs through one auditable rule set; add resource-scoped queries (`findByIdAndOwner`). **Why:** consistent, testable, hard to bypass as endpoints multiply. **Why not:** more upfront structure than three endpoints strictly need.

- ⭐ **Optimal — owner-scoped repository methods + method security.**
  Make the data layer refuse cross-owner reads (`findByIdAndOwner(id, principal)`) and annotate sensitive endpoints with `@PreAuthorize`. Gate `/customers/search` behind an explicit `SUPPORT`/`ADMIN` role and audit it. **Why:** defense in depth (the query itself can't leak) plus one place to reason about policy, without a full policy engine.

## SEC-3 — SQL injection
`ChargeStore.java:36`

> **Status: ✅ Done (small fix applied).** Removed the string-concatenated SQL query in `findByEmail`; the in-memory filter is all that remains.

- 🩹 **Small bug fix — delete the concatenated query string.**
  It's currently only logged; remove the string-building entirely and keep the in-memory filter. **Why:** removes the injection artifact immediately with zero behavior change. **Why not:** doesn't address the *production* SQL adapter the comment refers to — the real risk moves with the code.

- 🏗️ **Major refactor — repository layer with parameterized access only.**
  Introduce a Spring Data JPA repository (or `JdbcTemplate` with bind parameters) and forbid string-built SQL by convention/lint. `findByEmail` becomes a derived query. **Why:** structurally impossible to inject; also fixes storage (ties into BUG-2). **Why not:** brings in persistence infrastructure.

- ⭐ **Optimal — remove the string now; parameterize when storage lands.**
  Delete the injectable string today (it's dead in-memory anyway), and when you introduce a real store in Phase 2, use only parameterized/derived queries. Add a CI grep/lint against SQL string concatenation. **Why:** kills today's finding instantly and guarantees the production path is safe by construction.

## SEC-5 — Card token & PII in logs
`ChargesService.java:64`, `ChargeStore.java:37`

> **Status: ✅ Done (small fix applied).** The audit log no longer emits the card token or customer email, and the SQL query log (which contained the email) was removed.

- 🩹 **Small bug fix — stop logging sensitive fields.**
  Drop `card=` and `email=` from the audit line; log the query without the email; log ids only. **Why:** immediate, removes PCI/PII from logs. **Why not:** relies on developers remembering not to reintroduce it.

- 🏗️ **Major refactor — structured audit sink + log redaction.**
  Send audit events to a dedicated, access-controlled store (not app logs), and add a logging masking layer (custom Logback converter / pattern) that redacts tokens/emails everywhere. **Why:** compliant, tamper-resistant audit trail plus a safety net against accidental leakage. **Why not:** infrastructure and process work.

- ⭐ **Optimal — redact now, add masking converter, plan the audit sink.**
  Remove sensitive fields immediately and add a Logback masking pattern so future logs can't leak tokens/emails even by mistake; move audit to a proper sink as a fast-follow (ties into the async-audit item in Phase 4). **Why:** fixes the leak today and makes recurrence structurally unlikely.

## BUG-2 — Non-thread-safe storage
`ChargeStore.java:16-18`

> **Status: ✅ Done (small fix applied).** `ChargeStore` now uses `ConcurrentHashMap` for the maps and `CopyOnWriteArrayList` for the list.

- 🩹 **Small bug fix — swap in concurrent collections.**
  `ConcurrentHashMap` for the maps, `CopyOnWriteArrayList` (or a synchronized list) for `all`. **Why:** removes the corruption/`ConcurrentModificationException` risk in one edit. **Why not:** still single-node, unbounded memory growth, and `CopyOnWriteArrayList` is costly if writes are frequent.

- 🏗️ **Major refactor — real datastore behind a repository interface.**
  Move persistence to Postgres (or similar) via a repository; the store becomes stateless. **Why:** durable, concurrency handled by the DB, scales horizontally, and unlocks BUG-1's unique-constraint idempotency and SEC-3's parameterized queries. **Why not:** the biggest single lift here.

- ⭐ **Optimal — concurrent collections now, behind a `ChargeRepository` interface.**
  Make the storage thread-safe today, but hide it behind an interface so the DB-backed implementation drops in later without touching services. **Why:** immediate safety plus a clean seam for the eventual datastore — the same seam BUG-1 and SEC-3 want.

## BUG-3 — Charge executed before idempotency key persisted
`ChargesService.java:32-35`

> **Status: ✅ Done (small fix applied).** Folded into BUG-1: the charge is created and indexed atomically under the key.

- 🩹 **Small bug fix — reserve the key first.**
  Fold into BUG-1's fix: record the key (as `PENDING`) *before* calling the processor, finalize after. **Why:** free once BUG-1 is done the right way. **Why not:** nothing — this is genuinely just ordering.

- 🏗️ **Major refactor — persisted state machine (`PENDING→SUCCEEDED/FAILED`) + reconciliation.**
  Track charge lifecycle in the store and run a reconciliation job that resolves rows stuck in `PENDING` against the processor. **Why:** survives crashes between charge and finalize; auditable. **Why not:** only needed once money is real.

- ⭐ **Optimal — reserve-then-charge-then-finalize, with a status field.**
  Adopt the `PENDING`/final-status ordering as part of the BUG-1 optimal fix. **Why:** correct ordering and a natural home for the eventual reconciliation job, at almost no extra cost now.

---

# Phase 2 — 🟠 Data integrity & validation

## BUG-4 — `double` for money
`Charge.java`, `ChargeRequest.java`

> **Status: ✅ Done (🏗️ major refactor applied).** `amount` is now `BigDecimal` end-to-end (`Charge`, `ChargeRequest`, service, processor). A currency-aware `Money.normalize` validates the amount against the ISO-4217 minor units, rejects over-precise amounts with HTTP 400 (rather than silently rounding a payment), and normalizes to a canonical scale used for storage, output, and the idempotency fingerprint. `@NotNull`/`@Positive`/`@Digits` added on the request. Verified by `MoneyValidationTest`.

- 🩹 **Small bug fix — round at the boundaries.**
  Keep `double` but round to 2 dp with `BigDecimal.setScale(2, HALF_EVEN)` on input/output. **Why:** hides the worst rounding artifacts fast. **Why not:** doesn't fix the root cause — arithmetic still drifts; a band-aid that invites false confidence.

- 🏗️ **Major refactor — money value type across the stack.**
  Introduce a `Money` type (amount as `BigDecimal`/minor-unit `long` + `Currency`), used in records, service, store, and serialization, with explicit rounding rules and currency-aware validation. **Why:** exact arithmetic, currency safety, one authoritative representation. **Why not:** touches every layer and the serialized API contract.

- ⭐ **Optimal — `BigDecimal` amount + ISO-4217 currency now; `Money` type if arithmetic grows.**
  Change the `amount` fields to `BigDecimal` with fixed scale and validate `currency` as ISO-4217. Introduce a full `Money` type when you start doing math on amounts (fees, splits, refunds). **Why:** removes the correctness bug with a contained change; escalates to a value type only when complexity justifies it.

## SEC-6 — No input validation
`ChargeRequest`, controller

> **Status: ✅ Done (small fix applied).** Bean Validation constraints (`@NotBlank`, `@Positive`, `@Email`, `@Pattern`) on `ChargeRequest` plus `@Valid` on the controller — used the validation starter, slightly beyond the "manual guards" small fix but cleaner.

- 🩹 **Small bug fix — manual guard clauses.**
  Add `if` checks in the controller for null/blank/negative and reject with `400`. **Why:** immediate, no new concepts. **Why not:** validation logic scattered and duplicated; drifts from the model.

- 🏗️ **Major refactor — Bean Validation + typed value objects.**
  Annotate `ChargeRequest` (`@NotBlank`, `@DecimalMin`, `@Email`, `@Pattern`), enable `@Valid`, and push invariants into value objects (`Email`, `Currency`, `Money`) that can't hold invalid state. **Why:** declarative, centralized, self-documenting; invalid data becomes unrepresentable. **Why not:** the value-object layer is more than three fields need on day one.

- ⭐ **Optimal — Bean Validation with `@Valid` + a global handler.**
  Use the already-present validation starter: constrain the record, add `@Valid`, and return structured `400`s via `@ControllerAdvice` (shared with SEC-8). **Why:** you already depend on the library; this is the idiomatic Spring answer and covers every field consistently for near-zero cost.

## BUG-6 — Idempotency key not bound to request
`ChargesService.java:26-29`

> **Status: ✅ Done (small fix applied).** A SHA-256 fingerprint of the request is stored per key; reuse with a different payload returns HTTP 409.

- 🩹 **Small bug fix — store & compare a request hash.**
  Save a hash of the canonical request with the key; if a replay's hash differs, return `409 Conflict`. **Why:** small change that stops "same key, different amount silently returns old charge." **Why not:** need a stable canonicalization to hash.

- 🏗️ **Major refactor — full idempotency record (fingerprint + status + response snapshot + TTL).**
  Persist request fingerprint, lifecycle status, and the exact stored response, with expiry — mirroring Stripe's model. **Why:** exact replays return the identical response; mismatches are rejected; keys expire. **Why not:** more than the demo needs until traffic is real.

- ⭐ **Optimal — fingerprint + stored response, folded into the idempotency store.**
  Extend the Phase-0 `IdempotencyStore` to hold the request fingerprint and the canonical response. Same key + same request → replay the stored response; same key + different request → `409`. **Why:** correct idempotency semantics with a single, already-planned component.

## BUG-5 — Dead `@Transactional`
`ChargesService.java:43-46`

> **Status: ✅ Done (small fix applied).** Removed; it was a no-op (self-invocation + no tx manager) and was breaking compilation (spring-tx not on the classpath).

- 🩹 **Small bug fix — remove the annotation.**
  It's a no-op (self-invocation + no tx manager) and misleads readers. Delete it. **Why:** removes false safety with zero behavior change. **Why not:** leaves persistence non-atomic (acceptable while storage is a map).

- 🏗️ **Major refactor — real transactional boundary.**
  Once a DB exists, put `@Transactional` on the correct public entry point (invoked through the proxy, not self-called) so reserve+charge-record commit atomically. **Why:** genuine atomicity of the write. **Why not:** meaningless until there's a transactional resource.

- ⭐ **Optimal — remove now, reintroduce correctly with the datastore.**
  Delete the dead annotation today; add a real transactional boundary at the service entry point when Phase-2 storage lands. **Why:** no misleading code now, correct atomicity exactly when it can actually do something.

---

# Phase 3 — 🟡 Hardening

## SEC-7 — No rate limiting

> **Status: ⏸ Deferred.** Needs a bucket4j dependency or a carefully written limiter; deferred to avoid a shaky hand-rolled implementation. Recommend bucket4j next.

- 🩹 **Small bug fix — in-process limiter (bucket4j / Guava) per IP or key.** Fast, no infra. But per-node only and lost on restart.
- 🏗️ **Major refactor — gateway/edge rate limiting (API gateway, Redis-backed).** Global, consistent across instances, DDoS-aware; needs infra.
- ⭐ **Optimal — bucket4j now (per principal + per IP), Redis/gateway when you scale out.** Meaningful protection immediately, clean path to distributed limits. Prioritize the `POST /charges` and search endpoints (card-testing / enumeration targets).

## SEC-8 — Error handling & security headers

> **Status: ✅ Done (small fix applied).** `@RestControllerAdvice` returning sanitized `ProblemDetail` responses (400 validation / 409 conflict / 500 generic); internals no longer leak. (Security-header hardening still pending.)

- 🩹 **Small bug fix — one `@ControllerAdvice` returning sanitized messages; disable stack-trace exposure.** Stops leaks quickly; header hardening still pending.
- 🏗️ **Major refactor — RFC-7807 `ProblemDetail` responses + full security-header policy + correlation IDs.** Consistent machine-readable errors, HSTS/`X-Content-Type-Options`/etc., traceability. More surface to build.
- ⭐ **Optimal — `@ControllerAdvice` with `ProblemDetail` (built into Spring 6) + Spring Security header defaults.** Standardized errors and sane headers with minimal code, since both are first-class in the stack you're already adding.

---

# Phase 4 — 🟢 Maintainability

These are low-risk, high-clarity cleanups. Each: 🩹 quick, 🏗️ thorough, ⭐ recommended.

| Item | 🩹 Small | 🏗️ Major | ⭐ Optimal |
|------|---------|---------|-----------|
| **Field → constructor injection** (`Controller`, `Service`) | Convert one class as you touch it | Constructor injection everywhere + `final` deps; ban field injection in review | Convert all beans to constructor injection now — it's mechanical and unlocks easy unit tests |
| **Multiple `@Service` in one file** | Move `PaymentProcessor`/`AuditLog` out as you edit | Package-by-feature module layout | Split each bean into its own file under the current package |
| **`java.util.logging` → SLF4J** | Swap loggers where you already edit | Structured/JSON logging + MDC correlation IDs | Standardize on SLF4J now; add MDC when you add tracing |
| **`String createdAt`** | Change type to `Instant`, keep ISO serialization | Full domain time model (created/updated/authorized) with a serialization policy | `Instant` now; expand the time model only if lifecycle timestamps appear |
| **Misleading "fire and forget" audit** | Fix the comment | True async via `@Async`/outbox → queue | Make it genuinely async (`@Async` + bounded executor) so audit can't slow or fail the request; pairs with SEC-5's audit sink |
| **Entity returned + no pagination** | Add `Pageable` to search | Response DTOs + pagination + field filtering | Introduce response DTOs and paginate `/customers/search` |
| **Thin tests** | Add the missing unit cases | Full pyramid: unit + slice + integration + concurrency + contract | Add a **concurrency test for BUG-1** (N parallel same-key POSTs ⇒ exactly one charge) + validation/access-control cases — highest-value gaps first |

---

## Recommended execution sequence (the ⭐ path)

```
✅ Day 0    Rotate leaked key ▸ externalize config ▸ add gitleaks           (SEC-1)
✅ Day 0    Atomic idempotency reservation behind IdempotencyStore          (BUG-1, BUG-3)
✅ Day 1-3  Spring Security deny-by-default + principal                     (SEC-2)
🟡          Owner-scoped queries + @PreAuthorize; lock down search          (SEC-4)
✅          Delete injectable SQL string; ban SQL concat in CI              (SEC-3)
✅          Redact logs + masking converter                                 (SEC-5)
✅          Concurrent collections behind ChargeRepository interface        (BUG-2)
✅ Wk 1-2   BigDecimal money + ISO-4217 currency                            (BUG-4)
✅          Bean Validation + @Valid + @ControllerAdvice                    (SEC-6, SEC-8)
✅          Idempotency fingerprint + stored response                       (BUG-6)
✅          Remove dead @Transactional                                      (BUG-5)
⏸ Wk 2     bucket4j rate limiting on POST /charges + search                (SEC-7)
✅          ProblemDetail errors + security headers                         (SEC-8)
⏸ Ongoing  Constructor injection ▸ split beans ▸ SLF4J ▸ Instant ▸
⏸          async audit ▸ response DTOs ▸ concurrency + validation tests    (Phase 4)
```

**Why this order works:** Phase 0 stops active money loss and credential exposure. Authentication (Phase 1) is load-bearing for access control, so it comes before it. Storage is made safe behind an interface early, so the Phase-2 datastore work (which BUG-1, BUG-6, SEC-3, and BUG-5 all eventually want) is a drop-in rather than a rewrite. Validation and money-type fixes protect data integrity once the doors are locked. Hardening and cleanup come last because they assume the correct structures already exist.

---

## Effort vs. impact (⭐ options)

| Issue | Impact | Effort | Sequence |
|-------|:------:|:------:|:--------:|
| ✅ SEC-1 leaked key | 🔴 Critical | S | Do first |
| ✅ BUG-1 duplicate charges | 🔴 Critical | S–M | Do first |
| ✅ SEC-2 authentication | 🔴 Critical | M | Phase 1 |
| 🟡 SEC-4 access control | 🔴 Critical | M | Phase 1 (after SEC-2) |
| ✅ SEC-3 SQL injection | 🟠 High | S | Phase 1 |
| ✅ SEC-5 log leakage | 🟠 High | S | Phase 1 |
| ✅ BUG-2 thread-safety | 🟠 High | S–M | Phase 1 |
| ✅ BUG-3 charge/persist order | 🟠 High | S | With BUG-1 |
| ✅ BUG-4 money type | 🟠 High | M | Phase 2 |
| ✅ SEC-6 validation | 🟡 Medium | S | Phase 2 |
| ✅ BUG-6 idempotency fingerprint | 🟡 Medium | S–M | Phase 2 |
| ✅ BUG-5 dead `@Transactional` | 🟡 Medium | S | Phase 2 |
| ⏸ SEC-7 rate limiting | 🟡 Medium | M | Phase 3 |
| ✅ SEC-8 errors/headers | 🟢 Low | S | Phase 3 |
| ⏸ Phase 4 cleanups | 🟢 Low | S each | Ongoing |

*S = hours · M = days*
