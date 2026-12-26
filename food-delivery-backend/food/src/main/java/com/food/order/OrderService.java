package com.food.order;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.food.common.ApiException;
import com.food.dispatch.JobQueue;
import com.food.location.Geo;
import com.food.location.LocationService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {
    private static final long PREP_SECONDS = 15 * 60;
    private final JdbcTemplate db;
    private final JobQueue queue;
    private final LocationService locations;
    private final ApplicationEventPublisher events;
    private final ObjectMapper json;

    OrderService(JdbcTemplate db, JobQueue queue, LocationService locations,
                 ApplicationEventPublisher events, ObjectMapper json) {
        this.db = db; this.queue = queue; this.locations = locations; this.events = events; this.json = json;
    }

    @Transactional
    public Order create(UUID customer, String key, OrderController.NewOrder req) {
        String items = toJson(req.items());
        String hash = sha256(toJson(req));
        UUID id = UUID.randomUUID();
        // A concurrent request with the same key blocks here until the first one commits.
        int fresh = db.update("INSERT INTO idempotency_keys VALUES (?,?,?,?) ON CONFLICT DO NOTHING",
            customer, key, hash, id);
        if (fresh == 0) {
            var old = db.queryForMap("SELECT request_hash, order_id FROM idempotency_keys WHERE customer_id=? AND idem_key=?",
                customer, key);
            if (!hash.equals(old.get("request_hash")))
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED",
                    "Key was already used with a different body");
            return find((UUID) old.get("order_id"));
        }
        Integer restaurant = db.queryForObject("SELECT count(*) FROM users WHERE id=? AND role='RESTAURANT'",
            Integer.class, req.restaurantId());
        if (restaurant == null || restaurant == 0) throw ApiException.notFound("Restaurant");
        BigDecimal total = req.items().stream()
            .map(i -> i.price().multiply(BigDecimal.valueOf(i.quantity())))
            .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        db.update("""
            INSERT INTO orders(id,customer_id,restaurant_id,status,payment_status,total,items,drop_lat,drop_lng)
            VALUES (?,?,?,'PLACED','PENDING',?,?,?,?)""",
            id, customer, req.restaurantId(), total, items, req.dropoff().lat(), req.dropoff().lng());
        addEvent(id, OrderStatus.PLACED);
        return find(id);
    }

    public Order find(UUID id) {
        return db.query("SELECT * FROM orders WHERE id=?", Order::map, id).stream().findFirst()
            .orElseThrow(() -> ApiException.notFound("Order"));
    }

    /** Row lock: every writer of an order goes through this first. */
    public Order lock(UUID id) {
        return db.query("SELECT * FROM orders WHERE id=? FOR UPDATE", Order::map, id).stream().findFirst()
            .orElseThrow(() -> ApiException.notFound("Order"));
    }

    public void requireAccess(Order o, UUID user, String role) {
        boolean ok = switch (role) {
            case "ADMIN" -> true;
            case "CUSTOMER" -> o.customerId().equals(user);
            case "RESTAURANT" -> o.restaurantId().equals(user);
            case "RIDER" -> user.equals(o.riderId());
            default -> false;
        };
        if (!ok) throw ApiException.forbidden();
    }

    @Transactional
    public Order move(UUID id, OrderStatus to, UUID user, String role) {
        Order o = lock(id);
        requireAccess(o, user, role);
        if (o.status() == to) return o;  // safe retry
        if (!o.status().canMove(to, role))
            throw ApiException.conflict("ILLEGAL_TRANSITION", o.status() + " -> " + to + " is not allowed for " + role);
        if (to == OrderStatus.ACCEPTED && !o.paymentStatus().equals("PAID"))
            throw ApiException.conflict("PAYMENT_REQUIRED", "Order is not paid yet");
        if ((to == OrderStatus.PICKED_UP || to == OrderStatus.DELIVERED) && o.riderId() == null)
            throw ApiException.conflict("NO_RIDER", "No rider is assigned");

        db.update("UPDATE orders SET status=? WHERE id=?", to.name(), id);
        addEvent(id, to);
        if (to == OrderStatus.READY) queue.enqueue(id, 0);
        if (to.terminal()) {
            if (o.riderId() != null)
                db.update("UPDATE users SET active_orders = active_orders - 1 WHERE id=?", o.riderId());
            db.update("UPDATE offers SET status='CANCELLED' WHERE order_id=? AND status='PENDING'", id);
        }
        if (to == OrderStatus.CANCELLED && o.paymentStatus().equals("PAID"))
            db.update("UPDATE orders SET payment_status='REFUND_PENDING' WHERE id=?", id);
        return find(id);
    }

    private void addEvent(UUID id, OrderStatus s) {
        db.update("INSERT INTO order_events(order_id,status) VALUES (?,?)", id, s.name());
        events.publishEvent(new OrderChanged(id));
    }

    public Map<String, Object> view(Order o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.id());
        m.put("status", o.status());
        m.put("total", o.total());
        m.put("payment_status", o.paymentStatus());
        m.put("customer_id", o.customerId());
        m.put("restaurant_id", o.restaurantId());
        m.put("rider_id", o.riderId());
        var rider = o.riderId() == null || o.status().terminal()
            ? Optional.<Geo.Point>empty() : locations.position(o.riderId());
        m.put("rider_location", rider.orElse(null));
        m.put("eta_seconds", eta(o, rider.orElse(null)));
        return m;
    }

    private Long eta(Order o, Geo.Point rider) {
        if (o.status().terminal()) return null;
        Geo.Point drop = new Geo.Point(o.dropLat(), o.dropLng());
        if (o.status() == OrderStatus.PICKED_UP)
            return Geo.travelSeconds(rider != null ? rider : restaurant(o), drop);
        Geo.Point shop = restaurant(o);
        long prep = o.status() == OrderStatus.READY ? 0
            : Math.max(60, PREP_SECONDS - Duration.between(o.createdAt(), Instant.now()).toSeconds());
        long toShop = rider == null ? 5 * 60 : Geo.travelSeconds(rider, shop);
        return Math.max(prep, toShop) + Geo.travelSeconds(shop, drop);
    }

    public Geo.Point restaurant(Order o) {
        return db.queryForObject("SELECT lat,lng FROM users WHERE id=?",
            (r, n) -> new Geo.Point(r.getDouble(1), r.getDouble(2)), o.restaurantId());
    }

    private String toJson(Object o) {
        try { return json.writeValueAsString(o); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
