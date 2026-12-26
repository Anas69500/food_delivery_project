package com.food.order;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

public record Order(UUID id, UUID customerId, UUID restaurantId, UUID riderId, OrderStatus status,
                    String paymentStatus, BigDecimal total, double dropLat, double dropLng, Instant createdAt) {
    static Order map(ResultSet r, int n) throws SQLException {
        return new Order(r.getObject("id", UUID.class), r.getObject("customer_id", UUID.class),
            r.getObject("restaurant_id", UUID.class), r.getObject("rider_id", UUID.class),
            OrderStatus.valueOf(r.getString("status")), r.getString("payment_status"), r.getBigDecimal("total"),
            r.getDouble("drop_lat"), r.getDouble("drop_lng"), r.getTimestamp("created_at").toInstant());
    }
}
