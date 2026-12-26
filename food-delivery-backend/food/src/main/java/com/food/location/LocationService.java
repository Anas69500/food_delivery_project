package com.food.location;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoSearchCommandArgs;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Only the latest position is kept: GEO set for "who is near", sorted set for "when last seen". */
@Service
public class LocationService {
    private static final String GEO = "riders:geo", SEEN = "riders:seen";
    private static final long SILENT_SECONDS = 60;
    private final StringRedisTemplate redis;

    LocationService(StringRedisTemplate redis) { this.redis = redis; }

    public void ping(UUID rider, double lat, double lng) {
        redis.opsForGeo().add(GEO, new Point(lng, lat), rider.toString());
        redis.opsForZSet().add(SEEN, rider.toString(), Instant.now().getEpochSecond());
    }

    public boolean online(String rider) {
        Double seen = redis.opsForZSet().score(SEEN, rider);
        return seen != null && seen > Instant.now().getEpochSecond() - SILENT_SECONDS;
    }

    public Optional<Geo.Point> position(UUID rider) {
        if (!online(rider.toString())) return Optional.empty();
        List<Point> p = redis.opsForGeo().position(GEO, rider.toString());
        if (p == null || p.isEmpty() || p.get(0) == null) return Optional.empty();
        return Optional.of(new Geo.Point(p.get(0).getY(), p.get(0).getX()));
    }

    /** Online riders within the radius, nearest first. */
    public List<UUID> nearest(double lat, double lng, double radiusKm) {
        var res = redis.opsForGeo().search(GEO, GeoReference.fromCoordinate(lng, lat),
            new Distance(radiusKm, Metrics.KILOMETERS),
            GeoSearchCommandArgs.newGeoSearchArgs().sortAscending().limit(100));
        if (res == null) return List.of();
        return res.getContent().stream().map(r -> r.getContent().getName())
            .filter(this::online).map(UUID::fromString).toList();
    }

    @Scheduled(fixedDelay = 5000)
    void dropSilentRiders() {
        var script = new DefaultRedisScript<>("""
            local s = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
            for _, m in ipairs(s) do
              redis.call('ZREM', KEYS[1], m)
              redis.call('ZREM', KEYS[2], m)
            end
            return #s
            """, Long.class);
        redis.execute(script, List.of(SEEN, GEO), String.valueOf(Instant.now().getEpochSecond() - SILENT_SECONDS));
    }
}
