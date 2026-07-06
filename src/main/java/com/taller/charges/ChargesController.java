package com.taller.charges;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
public class ChargesController {

    @Autowired private ChargesService service;
    @Autowired private ChargeStore store;

    @PostMapping("/charges")
    public ResponseEntity<Charge> createCharge(@Valid @RequestBody ChargeRequest req) {
        // Validation (SEC-6) runs via @Valid; a blank idempotency key is now rejected
        // by @NotBlank instead of a manual check.
        Charge charge = service.createCharge(req);
        return ResponseEntity.status(201).body(charge);
    }

    @GetMapping("/charges/{id}")
    public ResponseEntity<Charge> getCharge(@PathVariable String id) {
        Charge c = store.findById(id);
        return c == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(c);
    }

    @GetMapping("/customers/search")
    public List<Charge> searchCustomers(@RequestParam String email) {
        // NOTE: now gated behind API-key auth (SEC-2). Full per-owner access control
        // (SEC-4) still requires a user-identity model — tracked in the roadmap.
        return store.findByEmail(email);
    }
}
