package com.taller.charges;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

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
        // Idempotency check
        Charge existing = store.findByKey(req.idempotencyKey());
        if (existing != null) {
            return existing;
        }

        // Process the charge
        Charge charge = processor.charge(req);

        // Persist
        persist(req.idempotencyKey(), charge);

        // Audit — fire and forget so we don't slow down the response
        audit.logCharge(charge, req.customerEmail(), req.cardToken());

        return charge;
    }

    // NOTE: previously annotated @Transactional, which was a no-op here — it was
    // called via self-invocation (bypassing the Spring proxy) and there is no
    // transaction manager over the in-memory store. A real transactional boundary
    // should be reintroduced at the service entry point once a datastore exists (BUG-5).
    public void persist(String key, Charge charge) {
        store.save(key, charge);
    }
}

@Service
class PaymentProcessor {
    public Charge charge(ChargeRequest req) {
        // Simulate latency talking to the processor
        try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        String id = "ch_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return new Charge(id, req.amount(), req.currency(), req.customerEmail(), "succeeded", Instant.now().toString());
    }
}

@Service
class AuditLog {
    private static final Logger log = Logger.getLogger(AuditLog.class.getName());

    public void logCharge(Charge charge, String customerEmail, String cardToken) {
        log.info(String.format(
                "audit charge=%s amount=%s %s email=%s card=%s at=%s",
                charge.id(), charge.amount(), charge.currency(),
                customerEmail, cardToken, charge.createdAt()
        ));
    }
}
