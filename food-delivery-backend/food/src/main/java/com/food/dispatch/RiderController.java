package com.food.dispatch;

import com.food.common.ApiException;
import com.food.location.LocationService;
import com.food.order.OrderService;
import com.food.tracking.TrackingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/riders/{id}")
public class RiderController {
    record Ping(@NotNull @DecimalMin("-85.05") @DecimalMax("85.05") Double lat,
                @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {}

    private final LocationService locations;
    private final DispatchService dispatch;
    private final OrderService orders;
    private final TrackingService tracking;

    RiderController(LocationService locations, DispatchService dispatch, OrderService orders, TrackingService tracking) {
        this.locations = locations; this.dispatch = dispatch; this.orders = orders; this.tracking = tracking;
    }

    private static void self(Jwt jwt, UUID id) {
        if (!id.toString().equals(jwt.getSubject())) throw ApiException.forbidden();
    }

    @PostMapping("/location")
    Map<String, Object> location(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody Ping p) {
        self(jwt, id);
        locations.ping(id, p.lat(), p.lng());
        tracking.riderMoved(id);
        return Map.of("ok", true);
    }

    @GetMapping("/offers")
    Map<String, Object> offers(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        self(jwt, id);
        return Map.of("offers", dispatch.offers(id));
    }

    @PostMapping("/offers/{offerId}/accept")
    Map<String, Object> accept(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable UUID offerId) {
        self(jwt, id);
        return orders.view(dispatch.accept(id, offerId));
    }
}
