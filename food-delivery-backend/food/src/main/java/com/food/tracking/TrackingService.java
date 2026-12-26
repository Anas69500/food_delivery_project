package com.food.tracking;

import com.food.order.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** SSE hub. Subscribers live in memory, so run one instance (or add Redis pub/sub). */
@RestController
public class TrackingService {
    private final Map<UUID, List<SseEmitter>> subscribers = new ConcurrentHashMap<>();
    private final OrderService orders;
    private final JdbcTemplate db;

    TrackingService(OrderService orders, JdbcTemplate db) { this.orders = orders; this.db = db; }

    @GetMapping(value = "/api/orders/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter track(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        orders.requireAccess(orders.find(id), UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("role"));
        var emitter = new SseEmitter(30 * 60 * 1000L);
        var list = subscribers.computeIfAbsent(id, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);
        Runnable remove = () -> list.remove(emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        push(id);  // initial snapshot
        return emitter;
    }

    /** Fires only after commit, so clients never see a state that was rolled back. */
    @TransactionalEventListener(fallbackExecution = true)
    void changed(OrderChanged e) { push(e.orderId()); }

    public void riderMoved(UUID rider) {
        db.queryForList("SELECT id FROM orders WHERE rider_id=? AND status IN ('ACCEPTED','READY','PICKED_UP')",
            UUID.class, rider).forEach(this::push);
    }

    private void push(UUID orderId) {
        var list = subscribers.get(orderId);
        if (list == null || list.isEmpty()) return;
        Order o = orders.find(orderId);
        var view = orders.view(o);
        for (SseEmitter e : list) {
            synchronized (e) {
                try {
                    e.send(SseEmitter.event().name("order").data(view, MediaType.APPLICATION_JSON));
                    if (o.status().terminal()) e.complete();
                } catch (IOException | IllegalStateException ex) { list.remove(e); }
            }
        }
    }

    @Scheduled(fixedDelay = 15000)
    void heartbeat() {
        subscribers.values().forEach(list -> list.forEach(e -> {
            synchronized (e) {
                try { e.send(SseEmitter.event().comment("ping")); }
                catch (IOException | IllegalStateException ex) { list.remove(e); }
            }
        }));
    }
}
