package com.food.eval;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.food.auth.Tokens;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

/** Test hook. The bean does not exist unless EVAL_ENABLED=true. */
@RestController
@ConditionalOnProperty(name = "app.eval.enabled", havingValue = "true")
public class EvalController {
    record Near(@NotNull Double lat, @NotNull Double lng) {}
    record Actors(@Min(0) @Max(200) int riders, @Min(0) @Max(200) int restaurants, @Min(0) @Max(200) int customers,
                  @NotNull @Valid Near near, @JsonProperty("rider_capacity") @Min(1) @Max(20) Integer riderCapacity) {}

    private final JdbcTemplate db;
    private final Tokens tokens;
    EvalController(JdbcTemplate db, Tokens tokens) { this.db = db; this.tokens = tokens; }

    @PostMapping("/api/eval/actors")
    Map<String, Object> actors(@Valid @RequestBody Actors a) {
        int capacity = a.riderCapacity() == null ? 2 : a.riderCapacity();
        return Map.of("riders", make(a.riders(), "RIDER", a.near(), capacity),
            "restaurants", make(a.restaurants(), "RESTAURANT", a.near(), capacity),
            "customers", make(a.customers(), "CUSTOMER", a.near(), capacity));
    }

    private List<Map<String, Object>> make(int n, String role, Near near, int capacity) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            UUID id = UUID.randomUUID();
            db.update("INSERT INTO users(id,email,password_hash,role,lat,lng,capacity) VALUES (?,?,'!',?,?,?,?)",
                id, id + "@eval.local", role, near.lat(), near.lng(), capacity);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("token", tokens.issue(id, role));
            if (role.equals("RIDER")) m.put("capacity", capacity);
            out.add(m);
        }
        return out;
    }
}
