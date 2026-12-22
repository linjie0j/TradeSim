package com.tradesim.operations;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.LivenessState;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.mock.web.MockHttpServletRequest;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class InternalHealthControllerTest {
    private final ApplicationAvailability availability = mock(ApplicationAvailability.class);
    private final DataSource dataSource = mock(DataSource.class);
    private final InternalHealthController controller = new InternalHealthController(availability, dataSource);
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @BeforeEach
    void loopback() {
        request.setRemoteAddr("127.0.0.1");
    }

    @Test
    void rejectsNetworkClientsWithoutDatabaseAccess() {
        request.setRemoteAddr("172.20.0.5");
        request.addHeader("X-Forwarded-For", "127.0.0.1");
        assertEquals(404, controller.readiness(request).getStatusCode().value());
        assertEquals(404, controller.liveness(request).getStatusCode().value());
        verifyNoInteractions(dataSource);
    }

    @Test
    void readinessRequiresStartupAndDatabase() throws SQLException {
        when(availability.getReadinessState()).thenReturn(ReadinessState.REFUSING_TRAFFIC);
        assertEquals(503, controller.readiness(request).getStatusCode().value());
        verifyNoInteractions(dataSource);
        when(availability.getReadinessState()).thenReturn(ReadinessState.ACCEPTING_TRAFFIC);
        Connection connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.isValid(2)).thenReturn(true);
        assertEquals(200, controller.readiness(request).getStatusCode().value());
        verify(connection).close();
    }

    @Test
    void databaseFailureHasGenericResponse() throws SQLException {
        when(availability.getReadinessState()).thenReturn(ReadinessState.ACCEPTING_TRAFFIC);
        when(dataSource.getConnection()).thenThrow(new SQLException("private database detail"));
        var result = controller.readiness(request);
        assertEquals(503, result.getStatusCode().value());
        assertEquals("DOWN", result.getBody().get("status"));
        assertEquals(2, result.getBody().size());
    }

    @Test
    void livenessTracksApplicationState() {
        when(availability.getLivenessState()).thenReturn(LivenessState.CORRECT);
        assertEquals(200, controller.liveness(request).getStatusCode().value());
        when(availability.getLivenessState()).thenReturn(LivenessState.BROKEN);
        assertEquals(503, controller.liveness(request).getStatusCode().value());
    }
}
