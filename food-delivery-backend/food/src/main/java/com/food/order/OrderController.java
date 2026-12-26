package com.food.order;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.food.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    public record Item(@NotBlank String name, @Min(1) @Max(100) int quantity,
                       @NotNull @DecimalMin("0.01") @Digits(integer = 7, fraction = 2) BigDecimal price) {}
    public record Dropoff(@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
                          @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {}
    public record NewOrder(@NotNull @JsonAlias("restaurant_id") UUID restaurantId,
                           @NotEmpty @Size(max = 50) List<@Valid @NotNull Item> items,
                           @NotNull @Valid Dropoff dropoff) {}
    record NewStatus(@NotNull OrderStatus status) {}

    private final OrderService orders;
    OrderController(OrderService orders) { this.orders = orders; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> create(@AuthenticationPrincipal Jwt jwt,
                               @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody NewOrder body) {
        if (!"CUSTOMER".equals(jwt.getClaimAsString("role"))) throw ApiException.forbidden();
        if (key.isBlank() || key.length() > 200) throw ApiException.bad("Invalid Idempotency-Key");
        return orders.view(orders.create(UUID.fromString(jwt.getSubject()), key, body));
    }

    @PostMapping("/{id}/status")
    Map<String, Object> status(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                               @Valid @RequestBody NewStatus body) {
        return orders.view(orders.move(id, body.status(), UUID.fromString(jwt.getSubject()),
            jwt.getClaimAsString("role")));
    }

    @GetMapping("/{id}")
    Map<String, Object> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        Order o = orders.find(id);
        orders.requireAccess(o, UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("role"));
        return orders.view(o);
    }
}
