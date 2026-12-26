package com.food.dispatch;

import com.food.common.ApiException;
import com.food.location.Geo;
import com.food.location.LocationService;
import com.food.order.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lock order is always order row, then rider row. */
@Service
public class DispatchService {
    private final JdbcTemplate db;
    private final OrderService orders;
    private final LocationService locations;
    private final JobQueue queue;
    private final ApplicationEventPublisher events;
    @Value("${app.dispatch-radius-km}") double radiusKm;
    @Value("${app.offer-seconds}") int offerSeconds;

    DispatchService(JdbcTemplate db, OrderService orders, LocationService locations, JobQueue queue,
                    ApplicationEventPublisher events) {
        this.db = db; this.orders = orders; this.locations = locations; this.queue = queue; this.events = events;
    }

    /** Called only by the worker, inside its transaction. */
    public void dispatch(UUID orderId) {
        Order o = orders.lock(orderId);
        if (o.status() != OrderStatus.READY || o.riderId() != null) return;
        db.update("UPDATE offers SET status='EXPIRED' WHERE order_id=? AND status='PENDING' AND expires_at <= now()", orderId);
        Integer live = db.queryForObject("SELECT count(*) FROM offers WHERE order_id=? AND status='PENDING'",
            Integer.class, orderId);
        if (live != null && live > 0) return;  // its own expiry job will follow

        Geo.Point shop = orders.restaurant(o);
        Set<UUID> tried = new HashSet<>(db.queryForList(
            "SELECT rider_id FROM offers WHERE order_id=? AND created_at > now() - interval '2 minutes'",
            UUID.class, orderId));
        for (UUID rider : locations.nearest(shop.lat(), shop.lng(), radiusKm)) {
            if (tried.contains(rider) || !reserveSlot(rider)) continue;
            db.update("""
                INSERT INTO offers(id,order_id,rider_id,status,expires_at)
                VALUES (?,?,?,'PENDING', now() + make_interval(secs => ?))""",
                UUID.randomUUID(), orderId, rider, (double) offerSeconds);
            queue.enqueue(orderId, offerSeconds);
            return;
        }
        queue.enqueue(orderId, 5);  // nobody free right now
    }

    /** Locks the rider, then counts in a second statement so the count is fresh. */
    private boolean reserveSlot(UUID rider) {
        var free = db.queryForList(
            "SELECT capacity - active_orders FROM users WHERE id=? AND role='RIDER' FOR NO KEY UPDATE SKIP LOCKED",
            Integer.class, rider);
        if (free.isEmpty()) return false;
        Integer pending = db.queryForObject(
            "SELECT count(*) FROM offers WHERE rider_id=? AND status='PENDING' AND expires_at > now()",
            Integer.class, rider);
        return free.get(0) > (pending == null ? 0 : pending);
    }

    public List<Map<String, Object>> offers(UUID rider) {
        return db.queryForList(
            "SELECT id AS offer_id, order_id FROM offers WHERE rider_id=? AND status='PENDING' AND expires_at > now()", rider);
    }

    @Transactional
    public Order accept(UUID rider, UUID offerId) {
        var ids = db.queryForList("SELECT order_id FROM offers WHERE id=? AND rider_id=?", UUID.class, offerId, rider);
        if (ids.isEmpty()) throw ApiException.notFound("Offer");
        Order o = orders.lock(ids.get(0));
        if (rider.equals(o.riderId())) return o;  // retried accept
        if (o.status() != OrderStatus.READY || o.riderId() != null)
            throw ApiException.conflict("OFFER_UNAVAILABLE", "Order is no longer available");
        // clock_timestamp: we may have waited on the lock past the deadline
        int ok = db.update("UPDATE offers SET status='ACCEPTED' WHERE id=? AND status='PENDING' AND expires_at > clock_timestamp()",
            offerId);
        if (ok == 0) throw ApiException.conflict("OFFER_EXPIRED", "Offer expired");
        int slot = db.update("UPDATE users SET active_orders = active_orders + 1 WHERE id=? AND active_orders < capacity", rider);
        if (slot == 0) throw ApiException.conflict("AT_CAPACITY", "Rider is at capacity");  // rolls back
        db.update("UPDATE orders SET rider_id=? WHERE id=?", rider, o.id());
        events.publishEvent(new OrderChanged(o.id()));
        return orders.find(o.id());
    }
}
