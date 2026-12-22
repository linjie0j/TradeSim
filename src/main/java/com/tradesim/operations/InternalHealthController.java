package com.tradesim.operations;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.LivenessState;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.Map;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class InternalHealthController {

    private final ApplicationAvailability availability;
    private final DataSource dataSource;

    public InternalHealthController(ApplicationAvailability availability, DataSource dataSource) {
        this.availability = availability;
        this.dataSource = dataSource;
    }

    @GetMapping("/internal/health/liveness")
    public ResponseEntity<Map<String, String>> liveness(HttpServletRequest request) {
        if (!isLoopback(request)) {
            return ResponseEntity.notFound().build();
        }
        return health(availability.getLivenessState() == LivenessState.CORRECT);
    }

    @GetMapping("/internal/health/readiness")
    public ResponseEntity<Map<String, String>> readiness(HttpServletRequest request) {
        if (!isLoopback(request)) {
            return ResponseEntity.notFound().build();
        }
        if (availability.getReadinessState() != ReadinessState.ACCEPTING_TRAFFIC) {
            return health(false);
        }
        try (var connection = dataSource.getConnection()) {
            return health(connection.isValid(2));
        } catch (SQLException exception) {
            return health(false);
        }
    }

    private static boolean isLoopback(HttpServletRequest request) {
        return "127.0.0.1".equals(request.getRemoteAddr()) || "::1".equals(request.getRemoteAddr())
                || "0:0:0:0:0:0:0:1".equals(request.getRemoteAddr());
    }

    private static ResponseEntity<Map<String, String>> health(boolean healthy) {
        return ResponseEntity.status(healthy ? 200 : 503)
                .header("Cache-Control", "no-store")
                .body(Map.of("status", healthy ? "UP" : "DOWN", "version", "0.11.0"));
    }
}
