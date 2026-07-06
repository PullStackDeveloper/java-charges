package com.taller.charges;

/** Thrown when an idempotency key is reused with a different request payload (BUG-6). */
public class IdempotencyConflictException extends RuntimeException {
    public IdempotencyConflictException(String idempotencyKey) {
        super("Idempotency key reused with a different request: " + idempotencyKey);
    }
}
