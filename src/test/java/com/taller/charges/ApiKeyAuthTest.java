package com.taller.charges;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the API-key authentication filter (SEC-2) when it is enabled via
 * {@code security.api-key}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "security.api-key=test-secret")
class ApiKeyAuthTest {

    @LocalServerPort private int port;
    @Autowired private TestRestTemplate rest;

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private String body(String key) {
        return "{\"idempotencyKey\":\"" + key + "\",\"amount\":5.00,\"currency\":\"USD\","
                + "\"customerEmail\":\"a@b.com\",\"cardToken\":\"tok_visa\"}";
    }

    @Test
    void rejectsRequestWithoutApiKey() {
        // Use a body-less GET so the 401 isn't masked by the JDK HTTP client's
        // streaming-POST retry behaviour; the filter is path- and method-agnostic.
        ResponseEntity<String> resp = rest.exchange(url("/charges/anything"), HttpMethod.GET,
                HttpEntity.EMPTY, String.class);
        assertEquals(401, resp.getStatusCode().value());
    }

    @Test
    void acceptsRequestWithValidApiKey() {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        h.set("X-Api-Key", "test-secret");
        ResponseEntity<String> resp = rest.exchange(url("/charges"), HttpMethod.POST,
                new HttpEntity<>(body("auth_ok_key"), h), String.class);
        assertEquals(201, resp.getStatusCode().value());
    }
}
