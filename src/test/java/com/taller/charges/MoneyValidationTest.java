package com.taller.charges;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies BigDecimal money handling (BUG-4): exact scale and currency-aware validation. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MoneyValidationTest {

    @LocalServerPort private int port;
    @Autowired private TestRestTemplate rest;

    private ResponseEntity<String> post(String key, String amountJson, String currency) {
        String json = "{\"idempotencyKey\":\"" + key + "\",\"amount\":" + amountJson
                + ",\"currency\":\"" + currency + "\",\"customerEmail\":\"a@b.com\","
                + "\"cardToken\":\"tok_visa\"}";
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange("http://localhost:" + port + "/charges", HttpMethod.POST,
                new HttpEntity<>(json, h), String.class);
    }

    @Test
    void rejectsAmountWithTooManyDecimalsForUsd() {
        // 12.999 has more precision than USD's 2 minor units — reject rather than round a payment.
        assertEquals(400, post("money_usd_precise", "12.999", "USD").getStatusCode().value());
    }

    @Test
    void rejectsFractionalYen() {
        // JPY has 0 minor units; 100.5 is not a valid amount.
        assertEquals(400, post("money_jpy_frac", "100.5", "JPY").getStatusCode().value());
    }

    @Test
    void normalizesAmountScaleForUsd() {
        ResponseEntity<String> resp = post("money_usd_scale", "12.5", "USD");
        assertEquals(201, resp.getStatusCode().value());
        assertTrue(resp.getBody().contains("\"amount\":12.50"),
                "amount should be normalized to 2dp; body=" + resp.getBody());
    }

    @Test
    void rejectsUnknownCurrency() {
        assertEquals(400, post("money_bad_ccy", "10.00", "ZZZ").getStatusCode().value());
    }
}
