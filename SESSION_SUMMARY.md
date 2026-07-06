# Session Summary — Charges API Review & Remediation

**Project:** `com.taller:charges` (Spring Boot 3.3.4, Java 17)
**Date:** 2026-07-06
**Scope of session:** Analyze the service, produce a prioritized remediation roadmap, and implement fixes.
**Final build state:** ✅ `mvn test` → **BUILD SUCCESS**, **9/9 tests passing**.

---

## Table of contents
1. [Prompt-by-prompt log](#1-prompt-by-prompt-log)
2. [Artifacts generated (files)](#2-artifacts-generated-files)
3. [Consolidated roadmap status](#3-consolidated-roadmap-status)
4. [Test status](#4-test-status)
5. [Further actions](#5-further-actions)

---

## 1. Prompt-by-prompt log

### Prompt 1
> analise the project, and generate a report how it's working regarding, patterns, best practices, and security, I can see a few security issues, like exposed api-key, and missing auth.
>
> Save this in a md file

**What was done:** Read every source file, `pom.xml`, `README.md`, `setup.sh`, and the test. Analyzed architecture, patterns, best practices, security, and correctness. Wrote the findings to a report.

**Result:** Created **`PROJECT_ANALYSIS.md`** — a severity-tagged review identifying:
- 🔴 Critical: hardcoded live Stripe key; no authentication on any endpoint; idempotency race causing duplicate charges.
- 🟠 High: SQL-injection pattern in customer search; broken access control / IDOR; card token + PII written to logs; non-thread-safe in-memory storage.
- 🟡 Medium: `double` used for money; no input validation; ineffective `@Transactional`.
- Plus pattern/quality issues (field injection, multiple beans per file, `java.util.logging` vs SLF4J, String timestamps, no global error handling) and testing gaps.
- Confirmed both problems the README hinted at (duplicate charges + a security flag) were real.

### Prompt 2
> create a roadmap to fix all issues, by priority, and propose the solutions for these case, propose at last 2, and explain why, consider a major refactor, small bug fix, and optimal, you need to describe each

**What was done:** Turned every finding into a phased plan, and for each issue described **three** solution options — 🩹 small bug fix, 🏗️ major refactor, ⭐ optimal (recommended) — with the reasoning for and against each.

**Result:** Created **`REMEDIATION_ROADMAP.md`** with:
- A five-phase priority ordering (0 emergency → 4 maintainability), dependency-driven (e.g. authentication before access control).
- The three-option treatment for all 14 issues.
- A recommended day-by-day execution sequence and an effort-vs-impact table.

### Prompt 3
> let's start with the first one, with a optimal option

**What was done:** Implemented **SEC-1 (hardcoded secret)** with the ⭐ optimal option and verified the build.

**Result:**
- Removed the `sk_live_...` literal; injected the key via `@Value("${stripe.api-key}")` bound to the `STRIPE_API_KEY` env var; added a `@PostConstruct` guard that logs only the key's length, never the secret.
- Added supporting hygiene: `application.properties`, a **gitleaks** CI workflow, `.gitignore`, and a README Configuration note.
- **Discovered a pre-existing build break** unrelated to the change: `@Transactional` needs `spring-tx`, which isn't a declared/transitive dependency, so the project never compiled against its own POM. Since that annotation was **BUG-5** (a proven no-op: self-invocation + no tx manager), removed it — fixing the build and BUG-5 at once.
- Redacted the full key from `PROJECT_ANALYSIS.md` so the secret lives nowhere in the tree.
- **Verified:** `mvn test` → BUILD SUCCESS, 2/2 tests; startup guard fires correctly.
- Flagged manual follow-ups I can't perform: rotate/revoke the key, scrub git history.

### Prompt 4
> We need to fix most of we can, go ahead with the small fix, and in parallell update the changes on md roadmap

**What was done:** Applied the 🩹 small-fix option across every issue that could be safely done now, and — in parallel — ran a subagent to annotate the roadmap with statuses.

**Result — fixes applied and verified (5/5 tests):**
- **BUG-1 / BUG-3** duplicate charges — atomic idempotency reservation via `ConcurrentHashMap.computeIfAbsent` in `ChargeStore.getOrCreate(...)`; charge created + indexed atomically. New concurrency test (8 parallel same-key POSTs → 1 charge).
- **BUG-2** — `ConcurrentHashMap` + `CopyOnWriteArrayList`.
- **BUG-6** — SHA-256 request fingerprint per key; reuse with a different payload → 409 (card token hashed, not stored raw).
- **SEC-2** — `ApiKeyAuthFilter` (`X-Api-Key`, constant-time compare), enforced when `API_KEY` is set, disabled-with-warning otherwise. New auth test.
- **SEC-3** — removed the string-concatenated SQL query.
- **SEC-5** — audit log no longer emits card token/email; SQL query log removed.
- **SEC-6** — Bean Validation (`@NotBlank/@Positive/@Email/@Pattern`) + `@Valid`.
- **SEC-8** — `@RestControllerAdvice` returning sanitized `ProblemDetail` (400/409/500).

**Deferred (with reasons):** SEC-4 full IDOR (needs a user-identity model — partially mitigated by the API-key gate), SEC-7 rate limiting (needs bucket4j), BUG-4 money (chose to do the real fix later, not the band-aid), Phase 4 cleanups.

**Roadmap update:** Subagent added a *Progress log* table and a *Status* blockquote under all 14 issues, plus markers on the summary views. One test-client artifact (JDK HTTP client can't handle a 401 mid-POST-stream) was fixed by asserting rejection on a body-less GET.

### Prompt 5
> do the BigDecimal money refactor

**What was done:** Implemented **BUG-4** as the 🏗️ major refactor — `double` → `BigDecimal` end-to-end with currency-aware validation.

**Result (verified, 9/9 tests):**
- `Charge.amount` and `ChargeRequest.amount` are now `BigDecimal`; request constraints tightened (`@NotNull @Positive @Digits`).
- New `Money.normalize(amount, currency)`: validates ISO-4217 currency, **rejects over-precise amounts** (e.g. `12.999 USD`, `100.5 JPY`) with 400 instead of silently rounding, and normalizes to the currency's minor units.
- Normalized amount is used for storage, output, **and** the idempotency fingerprint, so `12.5` and `12.50` no longer falsely conflict.
- `InvalidMoneyException` → sanitized 400. New `MoneyValidationTest` (4 cases) confirms behavior, incl. `12.5 USD` → `"amount":12.50`.
- Roadmap BUG-4 flipped ⏸ → ✅ across all views.

### Prompt 6
> can you export in a md File, all prompts, md files, etc, Generated in this session, with a description, what was done, the roadmap, and further actions? You need to describe the results for each prompt

**What was done:** Produced this document.

**Result:** Created **`SESSION_SUMMARY.md`** (this file).

---

## 2. Artifacts generated (files)

### Documentation (Markdown)
| File | Origin | Purpose |
|------|--------|---------|
| `PROJECT_ANALYSIS.md` | Prompt 1 (key redacted in Prompt 4) | Severity-tagged analysis of patterns, best practices, security, correctness. |
| `REMEDIATION_ROADMAP.md` | Prompt 2 (updated Prompts 4–5) | Phased fix plan; three options per issue; live status log. |
| `SESSION_SUMMARY.md` | Prompt 6 | This session export. |

### Source code — created
| File | Issue(s) | Purpose |
|------|----------|---------|
| `ApiKeyAuthFilter.java` | SEC-2 | Shared-secret `X-Api-Key` authentication filter. |
| `ApiExceptionHandler.java` | SEC-8, BUG-4, BUG-6 | Global `@RestControllerAdvice` → sanitized `ProblemDetail`. |
| `IdempotencyConflictException.java` | BUG-6 | Signals key reuse with a different payload → 409. |
| `Money.java` | BUG-4 | Currency-aware money validation & normalization. |
| `InvalidMoneyException.java` | BUG-4 | Invalid amount/currency → 400. |
| `src/main/resources/application.properties` | SEC-1, SEC-2 | Externalized `stripe.api-key` and `security.api-key`. |
| `.gitignore` | SEC-1 | Ignore build output, IDE files, local secrets. |
| `.github/workflows/secret-scan.yml` | SEC-1 | gitleaks secret scanning in CI. |

### Source code — modified
| File | Issue(s) | Change |
|------|----------|--------|
| `ChargesService.java` | SEC-1, BUG-5, BUG-1/3/6, SEC-5, BUG-4 | Externalized key + guard; atomic idempotency + fingerprint; removed dead `@Transactional`; money normalization; audit no longer logs sensitive data. |
| `ChargeStore.java` | BUG-1/2/3/6, SEC-3 | Thread-safe collections; atomic `getOrCreate`; removed SQL string. |
| `ChargeRequest.java` | SEC-6, BUG-4 | Validation constraints; `amount` → `BigDecimal`. |
| `Charge.java` | BUG-4 | `amount` → `BigDecimal`. |
| `ChargesController.java` | SEC-6, SEC-2/4 | `@Valid`; notes on auth-gated search. |
| `README.md` | SEC-1 | Configuration section (env vars). |

### Tests — created
| File | Verifies |
|------|----------|
| `DuplicateChargeConcurrencyTest.java` | BUG-1 — 8 concurrent same-key POSTs → exactly one charge. |
| `ApiKeyAuthTest.java` | SEC-2 — 401 without key, 201 with valid key. |
| `MoneyValidationTest.java` | BUG-4 — over-precise/fractional/unknown-currency → 400; scale normalized. |

*(`ChargesControllerTest.java` and `ChargesApplication.java` were left unchanged.)*

---

## 3. Consolidated roadmap status

| Status | Issues |
|--------|--------|
| ✅ **Done** | SEC-1 (key), SEC-2 (auth), SEC-3 (SQLi), SEC-5 (log leakage), SEC-6 (validation), SEC-8 (error handling) · BUG-1 (dup charges), BUG-2 (thread-safety), BUG-3 (ordering), BUG-4 (money), BUG-5 (dead `@Transactional`), BUG-6 (fingerprint) |
| 🟡 **Partial** | SEC-4 (IDOR) — all endpoints gated by API key; full per-owner scoping needs a user-identity model |
| ⏸ **Deferred** | SEC-7 (rate limiting) · Phase 4 cleanups (constructor injection, split beans, SLF4J, `Instant` timestamps, async audit, response DTOs/pagination) |

**12 of 14 tracked issues fully resolved; 1 partial; 1 deferred.** See `REMEDIATION_ROADMAP.md` for the full three-option detail and per-issue status.

---

## 4. Test status

```
ChargesControllerTest          2 tests   ✅
ApiKeyAuthTest                 2 tests   ✅   (SEC-2)
MoneyValidationTest            4 tests   ✅   (BUG-4)
DuplicateChargeConcurrencyTest 1 test    ✅   (BUG-1)
------------------------------------------------
Tests run: 9, Failures: 0, Errors: 0     BUILD SUCCESS
```

---

## 5. Further actions

### Manual (cannot be done from code)
1. 🔴 **Rotate/revoke the leaked Stripe key** in the dashboard — it was committed in plaintext and must be treated as compromised.
2. **Set `API_KEY`** in real environments, or authentication stays disabled by design (a startup warning is logged).
3. **Scrub git history** if the repo is/was shared (`git filter-repo` / BFG) so the old key is purged from past commits.

### Engineering — recommended next steps
| Priority | Action | Notes |
|----------|--------|-------|
| High | **SEC-7 rate limiting** | Add bucket4j; throttle `POST /charges` and `/customers/search` (card-testing / enumeration targets). |
| High | **SEC-4 full IDOR fix** | Introduce user identity (OAuth2/JWT), then owner-scoped queries + `@PreAuthorize`; lock `/customers/search` to an admin role. |
| Medium | **Real datastore behind a repository interface** | Unlocks the durable versions of BUG-1 (DB-unique-constraint idempotency), SEC-3 (parameterized queries), BUG-5 (a real `@Transactional` boundary), and bounds memory growth. |
| Medium | **SEC-8 remainder** | Security headers (HSTS, `X-Content-Type-Options`, etc.). |
| Low | **BUG-4 → `Money` value type** | Promote to a full `Money` type once arithmetic (fees, splits, refunds) appears. |
| Low | **Phase 4 cleanups** | Constructor injection, split beans into files, SLF4J logging, `Instant` timestamps, genuinely-async audit, response DTOs + pagination. |

---

*Generated by Claude Code. All code changes in this session were compiled and tested (9/9 passing).*
