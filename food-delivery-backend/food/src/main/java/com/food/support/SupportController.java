package com.food.support;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.food.common.ApiException;
import com.food.order.OrderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class SupportController {
    record Ask(@NotBlank @Size(max = 500) String question, @JsonAlias("order_id") UUID orderId) {}

    private final SupportService support;
    private final OrderService orders;
    private final JdbcTemplate db;

    SupportController(SupportService support, OrderService orders, JdbcTemplate db) {
        this.support = support; this.orders = orders; this.db = db;
    }

    @PostMapping("/api/support/ask")
    Map<String, Object> ask(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Ask body) {
        UUID user = UUID.fromString(jwt.getSubject());
        UUID id = body.orderId() != null ? body.orderId() : db.queryForList(
            "SELECT id FROM orders WHERE customer_id=? ORDER BY created_at DESC LIMIT 1", UUID.class, user)
            .stream().findFirst().orElseThrow(() -> ApiException.notFound("Order"));
        var order = orders.find(id);
        orders.requireAccess(order, user, jwt.getClaimAsString("role"));  // checked before the model sees anything
        return support.answer(body.question(), order);
    }

    @GetMapping("/api/admin/delays")
    List<Map<String, Object>> delays() {
        return db.queryForList(
                "SELECT id FROM orders WHERE status NOT IN ('DELIVERED','CANCELLED') ORDER BY created_at LIMIT 200", UUID.class)
            .stream().map(id -> support.facts(orders.find(id)))
            .filter(f -> !f.get("delay_reason").equals("ON_TIME")).toList();
    }
}
