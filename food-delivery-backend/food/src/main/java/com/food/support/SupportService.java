package com.food.support;

import com.food.order.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
public class SupportService {
    private static final Pattern CLAIM = Pattern.compile(
        "\\b(?:is|was|been|it's|order's)\\s+(?:now\\s+|already\\s+|currently\\s+)?(placed|accepted|ready|picked up|delivered|cancelled)\\b",
        Pattern.CASE_INSENSITIVE);
    private final JdbcTemplate db;
    private final OrderService orders;
    private final RestClient http;
    @Value("${app.anthropic-key}") String key;
    @Value("${app.anthropic-model}") String model;

    SupportService(JdbcTemplate db, OrderService orders) {
        this.db = db; this.orders = orders;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(20));
        this.http = RestClient.builder().baseUrl("https://api.anthropic.com").requestFactory(factory).build();
    }

    /** The data behind the get_order tool. */
    public Map<String, Object> facts(Order o) {
        var timeline = db.query("SELECT status, at FROM order_events WHERE order_id=? ORDER BY id",
            (r, n) -> Map.<String, Object>of("status", r.getString(1), "at", r.getTimestamp(2).toInstant().toString()), o.id());
        Instant since = Instant.parse((String) timeline.get(timeline.size() - 1).get("at"));
        var view = orders.view(o);
        view.put("timeline", timeline);
        view.put("delay_reason", DelayClassifier.classify(o.status(), o.paymentStatus().equals("PAID"),
            o.riderId() != null, Duration.between(since, Instant.now())));
        return view;
    }

    public Map<String, Object> answer(String question, Order o) {
        var facts = facts(o);
        String text = null;
        if (!key.isBlank()) {
            try { text = askModel(question, facts); }
            catch (RuntimeException e) { LoggerFactory.getLogger(getClass()).warn("Model call failed", e); }
        }
        boolean fromModel = text != null && grounded(text, facts);
        return Map.of("order_id", o.id(), "status", o.status(), "delay_reason", facts.get("delay_reason"),
            "answer", fromModel ? text : template(facts), "source", fromModel ? "model" : "template");
    }

    /** Reject any answer claiming a state the order never reached. */
    @SuppressWarnings("unchecked")
    static boolean grounded(String text, Map<String, Object> facts) {
        Set<String> reached = new HashSet<>();
        ((List<Map<String, Object>>) facts.get("timeline")).forEach(e -> reached.add((String) e.get("status")));
        var m = CLAIM.matcher(text);
        while (m.find())
            if (!reached.contains(m.group(1).toUpperCase(Locale.ROOT).replace(' ', '_'))) return false;
        return true;
    }

    @SuppressWarnings("unchecked")
    private String askModel(String question, Map<String, Object> facts) {
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "user", "content", question));
        var tool = Map.of("name", "get_order", "description", "Live data for the customer's order",
            "input_schema", Map.of("type", "object", "properties", Map.of()));
        boolean used = false;
        for (int turn = 0; turn < 3; turn++) {
            Map<String, Object> res = http.post().uri("/v1/messages")
                .header("x-api-key", key).header("anthropic-version", "2023-06-01")
                .body(Map.of("model", model, "max_tokens", 1024, "tools", List.of(tool), "messages", messages,
                    "system", "You are food delivery support. Always call get_order first. State only facts from it. "
                        + "Never guess a status or a cause. Answer in at most 3 sentences."))
                .retrieve().body(Map.class);
            var content = (List<Map<String, Object>>) res.get("content");
            if (!"tool_use".equals(res.get("stop_reason"))) {
                if (!used) return null;  // answered without looking: reject
                return content.stream().filter(b -> "text".equals(b.get("type")))
                    .map(b -> (String) b.get("text")).findFirst().orElse(null);
            }
            used = true;
            messages.add(Map.of("role", "assistant", "content", content));
            var results = content.stream().filter(b -> "tool_use".equals(b.get("type")))
                .map(b -> Map.of("type", "tool_result", "tool_use_id", b.get("id"), "content", facts.toString()))
                .toList();
            messages.add(Map.of("role", "user", "content", results));
        }
        return null;
    }

    private String template(Map<String, Object> f) {
        String s = "Your order status is " + f.get("status") + ".";
        if (f.get("eta_seconds") instanceof Long eta) s += " Estimated arrival in about " + Math.max(1, eta / 60) + " minutes.";
        String reason = (String) f.get("delay_reason");
        return s + switch (reason) {
            case "AWAITING_PAYMENT" -> " We have not received your payment yet.";
            case "RESTAURANT_NOT_ACCEPTING" -> " The restaurant has not accepted it yet.";
            case "KITCHEN_DELAY" -> " The kitchen is taking longer than usual.";
            case "NO_RIDER_AVAILABLE" -> " We are still looking for a rider.";
            case "RIDER_SLOW_TO_PICKUP" -> " The rider has not picked it up yet.";
            case "SLOW_DELIVERY" -> " Delivery is taking longer than usual.";
            default -> "";
        };
    }
}
