package com.food;

import static com.food.order.OrderStatus.*;
import static org.junit.jupiter.api.Assertions.*;

import com.food.payment.Signature;
import com.food.support.DelayClassifier;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RulesTest {
    @Test void stateMachine() {
        assertTrue(PLACED.canMove(ACCEPTED, "RESTAURANT"));
        assertFalse(PLACED.canMove(READY, "ADMIN"));
        assertFalse(PICKED_UP.canMove(CANCELLED, "ADMIN"));
        assertFalse(ACCEPTED.canMove(CANCELLED, "CUSTOMER"));
    }

    @Test void webhookSignature() {
        byte[] body = "{\"id\":\"e1\"}".getBytes();
        String header = "t=1000,v1=" + Signature.sign("s", "1000", body);
        assertTrue(Signature.valid(header, body, "s", 1010));
        assertFalse(Signature.valid(header, "{}".getBytes(), "s", 1010));
        assertFalse(Signature.valid(header, body, "s", 2000));
    }

    @Test void delayReasons() {
        assertEquals("NO_RIDER_AVAILABLE", DelayClassifier.classify(READY, true, false, Duration.ofMinutes(4)));
        assertEquals("ON_TIME", DelayClassifier.classify(ACCEPTED, true, false, Duration.ofMinutes(4)));
    }
}
