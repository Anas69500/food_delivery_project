package com.food.dispatch;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Background consumer. SKIP LOCKED lets several instances share the queue. */
@Component
public class DispatchWorker {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final DispatchService dispatch;

    DispatchWorker(JdbcTemplate db, TransactionTemplate tx, DispatchService dispatch) {
        this.db = db; this.tx = tx; this.dispatch = dispatch;
    }

    @Scheduled(fixedDelay = 500)
    void drain() {
        for (int i = 0; i < 100 && runOne(); i++) { }
    }

    private boolean runOne() {
        var current = new AtomicReference<Long>();
        try {
            return Boolean.TRUE.equals(tx.execute(s -> {
                var rows = db.queryForList(
                    "SELECT id, order_id FROM jobs WHERE run_at <= now() ORDER BY run_at, id LIMIT 1 FOR UPDATE SKIP LOCKED");
                if (rows.isEmpty()) return false;
                current.set((Long) rows.get(0).get("id"));
                dispatch.dispatch((UUID) rows.get(0).get("order_id"));
                db.update("DELETE FROM jobs WHERE id=?", current.get());
                return true;
            }));
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(getClass()).warn("Dispatch job failed, will retry", e);
            if (current.get() != null)
                db.update("UPDATE jobs SET run_at = now() + interval '2 seconds' WHERE id=?", current.get());
            return false;
        }
    }
}
