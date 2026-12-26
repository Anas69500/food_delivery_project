package com.food.auth;

import com.food.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    record Register(@NotBlank @Email String email, @NotBlank @Size(min = 8, max = 72) String password,
                    @NotNull @Pattern(regexp = "CUSTOMER|RESTAURANT|RIDER") String role,
                    @DecimalMin("-85.05") @DecimalMax("85.05") Double lat,
                    @DecimalMin("-180") @DecimalMax("180") Double lng) {}
    record Login(@NotBlank String email, @NotBlank String password) {}

    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    private final Tokens tokens;
    @Value("${app.admin-email}") String adminEmail;
    @Value("${app.admin-password}") String adminPassword;

    AuthController(JdbcTemplate db, PasswordEncoder passwords, Tokens tokens) {
        this.db = db; this.passwords = passwords; this.tokens = tokens;
    }

    @EventListener(ApplicationReadyEvent.class)
    void seedAdmin() {
        if (adminEmail.isBlank() || adminPassword.isBlank()) return;
        db.update("INSERT INTO users(id,email,password_hash,role) VALUES (?,?,?,'ADMIN') ON CONFLICT (email) DO NOTHING",
            UUID.randomUUID(), adminEmail, passwords.encode(adminPassword));
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Object> register(@Valid @RequestBody Register r) {
        if (r.role().equals("RESTAURANT") && (r.lat() == null || r.lng() == null))
            throw ApiException.bad("Restaurants need lat and lng");
        UUID id = UUID.randomUUID();
        try {
            db.update("INSERT INTO users(id,email,password_hash,role,lat,lng) VALUES (?,?,?,?,?,?)",
                id, r.email(), passwords.encode(r.password()), r.role(), r.lat(), r.lng());
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("EMAIL_TAKEN", "Email already registered");
        }
        return Map.of("id", id, "token", tokens.issue(id, r.role()));
    }

    @PostMapping("/login")
    Map<String, Object> login(@Valid @RequestBody Login l) {
        var rows = db.queryForList("SELECT id,password_hash,role FROM users WHERE email=?", l.email());
        if (rows.isEmpty() || !passwords.matches(l.password(), (String) rows.get(0).get("password_hash")))
            throw new ApiException(HttpStatus.UNAUTHORIZED, "BAD_CREDENTIALS", "Wrong email or password");
        UUID id = (UUID) rows.get(0).get("id");
        return Map.of("id", id, "token", tokens.issue(id, (String) rows.get(0).get("role")));
    }
}
