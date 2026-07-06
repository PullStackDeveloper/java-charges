package com.taller.charges;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the idempotency race fix (BUG-1): many concurrent requests carrying the
 * same idempotency key must all resolve to a single charge — not one charge each.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DuplicateChargeConcurrencyTest {

    @LocalServerPort private int port;
    @Autowired private TestRestTemplate rest;

    @Test
    void concurrentSameKeyProducesOneCharge() throws Exception {
        int n = 8;
        String json = "{\"idempotencyKey\":\"race_key\",\"amount\":10.00,\"currency\":\"USD\","
                + "\"customerEmail\":\"race@example.com\",\"cardToken\":\"tok_visa\"}";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<String> entity = new HttpEntity<>(json, headers);

        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Charge>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            futures.add(pool.submit(() -> {
                start.await();   // release all threads at once to maximize contention
                return rest.postForEntity(
                        "http://localhost:" + port + "/charges", entity, Charge.class).getBody();
            }));
        }
        start.countDown();

        Set<String> ids = new HashSet<>();
        for (Future<Charge> f : futures) {
            ids.add(f.get(10, TimeUnit.SECONDS).id());
        }
        pool.shutdown();

        assertEquals(1, ids.size(), "expected exactly one charge id, got " + ids);
    }
}
