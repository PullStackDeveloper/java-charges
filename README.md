# Charges API (Java / Spring Boot)

Small payments service. Exposes `POST /charges` (idempotent), `GET /charges/{id}`, and `GET /customers/search?email=`.

## Configuration

The Stripe secret key is read from the `STRIPE_API_KEY` environment variable
(never hard-coded). Set it before running against a real processor:

```bash
export STRIPE_API_KEY="sk_live_..."
```

If unset, the app still boots (empty key) for local/dev/test.

## Run

```bash
mvn spring-boot:run
```

The API listens on `http://localhost:8080`.

## Quick smoke test

```bash
curl -X POST http://localhost:8080/charges \
  -H "Content-Type: application/json" \
  -d '{"idempotencyKey":"k1","amount":12.50,"currency":"USD","customerEmail":"a@b.com","cardToken":"tok_visa"}'
```

## What's known broken

Customers are reporting two issues:
1. Some are seeing duplicate charges for the same purchase.
2. Our security team flagged something on this endpoint in their last review.

There may be more. Find what you can.
