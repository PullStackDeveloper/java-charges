package com.taller.charges;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

@Component
public class ChargeStore {

    // Thread-safe stores: this bean is a singleton hit concurrently by request threads (BUG-2).
    private final Map<String, Charge> byKey = new ConcurrentHashMap<>();
    private final Map<String, Charge> byId = new ConcurrentHashMap<>();
    private final Map<String, String> fingerprintByKey = new ConcurrentHashMap<>();
    private final List<Charge> all = new CopyOnWriteArrayList<>();

    /**
     * Atomically returns the charge for {@code key}, creating it exactly once.
     * Concurrent callers with the same key block until the winner finishes and then
     * receive the winner's charge — closing the duplicate-charge race (BUG-1/BUG-3).
     *
     * <p>If the key was already used with a different request fingerprint, throws
     * {@link IdempotencyConflictException} (BUG-6).
     */
    public Charge getOrCreate(String key, String fingerprint, Supplier<Charge> creator) {
        Charge charge = byKey.computeIfAbsent(key, k -> {
            Charge created = creator.get();            // may throw -> nothing is persisted, key stays free
            fingerprintByKey.put(k, fingerprint);
            byId.put(created.id(), created);
            all.add(created);
            return created;
        });
        String stored = fingerprintByKey.get(key);
        if (stored != null && !stored.equals(fingerprint)) {
            throw new IdempotencyConflictException(key);
        }
        return charge;
    }

    public Charge findById(String id) {
        return byId.get(id);
    }

    public List<Charge> findByEmail(String email) {
        // In-memory filter only. SEC-3: the previous string-concatenated SQL query,
        // which was an injection vector, has been removed. A real datastore MUST use
        // parameterized queries here.
        List<Charge> results = new ArrayList<>();
        for (Charge c : all) {
            if (c.customerEmail().equals(email)) {
                results.add(c);
            }
        }
        return results;
    }
}
