package com.food.dispatch;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Durable delayed queue in Postgres. Enqueueing joins the caller's transaction, so no job is lost. */
@Component
public class JobQueue {
    private final JdbcTemplate db;
    JobQueue(JdbcTemplate db) { this.db = db; }

    public void enqueue(UUID orderId, int delaySeconds) {
        db.update("INSERT INTO jobs(order_id, run_at) VALUES (?, now() + make_interval(secs => ?))",
            orderId, (double) delaySeconds);
    }
}
