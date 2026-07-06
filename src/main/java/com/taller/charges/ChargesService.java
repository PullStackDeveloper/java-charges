package com.taller.charges;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.UUID;
import java.util.logging.Logger;

@Service
public class ChargesService {

    private static final Logger log = Logger.getLogger(ChargesService.class.getName());

    // Stripe secret key, injected from the STRIPE_API_KEY environment variable
    // (bound via application.properties). Secrets must never be hard-coded in source.
    @Value("${stripe.api-key}")
    private String stripeApiKey;

    @Autowired private ChargeStore store;
    @Autowired private PaymentProcessor processor;
    @Autowired private AuditLog audit;

    @PostConstruct
    void verifyStripeConfig() {
        if (stripeApiKey == null || stripeApiKey.isBlank()) {
            log.warning("STRIPE_API_KEY is not configured; "
                    + "charge processing will fail against the real payment processor.");
        } else {
            // Never log the secret itself — confirm presence only.
            log.info("Stripe API key loaded (length=" + stripeApiKey.length() + ").");
        }
    }

    public Charge createCharge(ChargeRequest req) {
        // Validate + normalize money to the currency's minor units (BUG-4) before doing
        // anything else, so the amount that is charged, stored, and fingerprinted is
        // canonical and exact.
        BigDecimal amount = Money.normalize(req.amount(), req.currency());

        // Atomically claim the idempotency key and create the charge exactly once
        // (BUG-1/BUG-3). A reused key with a different payload is rejected (BUG-6).
        return store.getOrCreate(req.idempotencyKey(), fingerprint(amount, req), () -> {
            Charge charge = processor.charge(req, amount);
            audit.logCharge(charge);
            return charge;
        });
    }

    /**
     * Stable hash of the meaningful request fields, so key reuse can be validated without
     * storing the raw card token (SEC-5). Uses the normalized amount so equivalent amounts
     * (e.g. 12.5 and 12.50) fingerprint identically (BUG-4/BUG-6).
     */
    private static String fingerprint(BigDecimal amount, ChargeRequest req) {
        String canonical = amount.toPlainString() + "|" + req.currency() + "|"
                + req.customerEmail() + "|" + req.cardToken();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e); // never happens on a standard JRE
        }
    }
}

@Service
class PaymentProcessor {
    public Charge charge(ChargeRequest req, BigDecimal amount) {
        // Simulate latency talking to the processor
        try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        String id = "ch_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return new Charge(id, amount, req.currency(), req.customerEmail(), "succeeded", Instant.now().toString());
    }
}

@Service
class AuditLog {
    private static final Logger log = Logger.getLogger(AuditLog.class.getName());

    public void logCharge(Charge charge) {
        // SEC-5: never log card tokens or customer PII. Non-sensitive fields only.
        log.info(String.format(
                "audit charge=%s amount=%s %s status=%s at=%s",
                charge.id(), charge.amount(), charge.currency(),
                charge.status(), charge.createdAt()
        ));
    }
}
