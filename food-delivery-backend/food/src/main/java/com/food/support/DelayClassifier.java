package com.food.support;

import com.food.order.OrderStatus;
import java.time.Duration;

public final class DelayClassifier {
    private DelayClassifier() {}

    /** Deterministic rules on how long the order has sat in its current state. */
    public static String classify(OrderStatus status, boolean paid, boolean hasRider, Duration inState) {
        long min = inState.toMinutes();
        return switch (status) {
            case PLACED -> !paid ? (min >= 5 ? "AWAITING_PAYMENT" : "ON_TIME")
                                 : (min >= 3 ? "RESTAURANT_NOT_ACCEPTING" : "ON_TIME");
            case ACCEPTED -> min >= 20 ? "KITCHEN_DELAY" : "ON_TIME";
            case READY -> !hasRider ? (min >= 3 ? "NO_RIDER_AVAILABLE" : "ON_TIME")
                                    : (min >= 10 ? "RIDER_SLOW_TO_PICKUP" : "ON_TIME");
            case PICKED_UP -> min >= 30 ? "SLOW_DELIVERY" : "ON_TIME";
            case DELIVERED, CANCELLED -> "NOT_APPLICABLE";
        };
    }
}
