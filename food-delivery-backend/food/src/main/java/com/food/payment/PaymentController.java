package com.food.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.food.common.ApiException;
import com.food.order.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
public class PaymentController {
    private final JdbcTemplate db;
    private final OrderService orders;
    private final ObjectMapper json;
    private final ApplicationEventPublisher events;
    @Value("${app.webhook-secret}") String secret;

    PaymentController(JdbcTemplate db, OrderService orders, ObjectMapper json, ApplicationEventPublisher events) {
        this.db = db; this.orders = orders; this.json = json; this.events = events;
    }

    @PostMapping("/api/payments/webhook")
    @Transactional
    public Map<String, Object> webhook(@RequestHeader(value = "X-Signature", required = false) String signature,
                                       @RequestBody byte[] raw) {
        if (!Signature.valid(signature, raw, secret, Instant.now().getEpochSecond()))
            throw new ApiException(HttpStatus.UNAUTHORIZED, "BAD_SIGNATURE", "Signature check failed");
        String eventId, type;
        UUID orderId;
        BigDecimal amount;
        try {
            JsonNode n = json.readTree(raw);
            eventId = n.path("id").asText("");
            type = n.path("type").asText("");
            if (eventId.isBlank()) throw ApiException.bad("Missing event id");
            if (!type.equals("payment.succeeded")) return Map.of("received", true, "ignored", true);
            orderId = UUID.fromString(n.path("data").path("order_id").asText(""));
            amount = new BigDecimal(n.path("data").path("amount").asText(""));
        } catch (IOException | IllegalArgumentException e) {
            throw ApiException.bad("Malformed event");
        }
        Order o = orders.lock(orderId);
        if (db.update("INSERT INTO payment_events(id,order_id) VALUES (?,?) ON CONFLICT DO NOTHING", eventId, orderId) == 0)
            return Map.of("received", true, "duplicate", true);
        if (amount.compareTo(o.total()) != 0)  // exception rolls the event insert back
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "AMOUNT_MISMATCH", "Amount differs from order total");
        if (o.paymentStatus().equals("PENDING")) {
            String next = o.status() == OrderStatus.CANCELLED ? "REFUND_PENDING" : "PAID";
            db.update("UPDATE orders SET payment_status=? WHERE id=?", next, orderId);
            events.publishEvent(new OrderChanged(orderId));
        }
        return Map.of("received", true);
    }
}
