package com.food.common;

import java.util.Map;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Every error has the shape {"error":{"code","message"}}. */
@RestControllerAdvice
public class ApiErrors {
    public static Map<String, Object> body(String code, String message) {
        return Map.of("error", Map.of("code", code, "message", message));
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<?> api(ApiException e) {
        return ResponseEntity.status(e.status).body(body(e.code, e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<?> invalid(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
            .map(f -> f.getField() + " " + f.getDefaultMessage()).sorted().reduce((a, b) -> a + "; " + b)
            .orElse("Invalid request");
        return ResponseEntity.badRequest().body(body("VALIDATION_ERROR", msg));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<?> unreadable(Exception e) {
        return ResponseEntity.badRequest().body(body("VALIDATION_ERROR", "Malformed request"));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> other(Exception e) {
        if (e instanceof ErrorResponse er) {   // 404 route, 405, missing header, etc.
            HttpStatus s = HttpStatus.valueOf(er.getStatusCode().value());
            return ResponseEntity.status(s).body(body(s.name(), er.getBody().getDetail() == null
                ? s.getReasonPhrase() : er.getBody().getDetail()));
        }
        LoggerFactory.getLogger(ApiErrors.class).error("Unhandled", e);
        return ResponseEntity.internalServerError().body(body("INTERNAL_ERROR", "Something went wrong"));
    }
}
