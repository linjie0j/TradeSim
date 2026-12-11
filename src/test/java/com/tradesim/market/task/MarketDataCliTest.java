package com.tradesim.market.task;

import com.tradesim.market.service.MarketDataTaskResult;
import com.tradesim.market.service.MarketDataTaskService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.time.LocalDate;

import static com.tradesim.market.service.MarketDataTaskResult.Status.*;
import static com.tradesim.market.service.MarketDataTaskResult.Trigger.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarketDataCliTest {

    @Test
    void noCommandKeepsNormalApplicationMode() {
        assertNull(parse("--server.port=0"));
    }

    @Test
    void invalidOrIncompleteArgumentsAreRejectedBeforeBootstrapping() {
        assertThrows(IllegalArgumentException.class, () -> parse("--market-data.command=bad"));
        assertThrows(IllegalArgumentException.class, () -> parse("--market-data.command=daily-bar"));
        assertThrows(IllegalArgumentException.class, () -> parse("--market-data.start-date=2026-12-08"));
        assertThrows(IllegalArgumentException.class, () -> parse("--market-data.command=security-basic",
                "--market-data.start-date=2026-12-08"));
        assertThrows(IllegalArgumentException.class, () -> parse("--market-data.command=trade-calendar",
                "--market-data.start-date=2026-02-30", "--market-data.end-date=2026-12-08"));
        assertThrows(IllegalArgumentException.class, () -> parse("--market-data.command=initial-daily-bar",
                "--market-data.start-date=2026-12-08", "--market-data.end-date=2026-12-07"));
    }

    @Test
    void routesCommandsAndReportsBusinessAndFinalLogFailures() {
        var tasks = mock(MarketDataTaskService.class);
        var start = LocalDate.of(2026, 12, 7);
        var end = start.plusDays(1);
        when(tasks.securityBasic()).thenReturn(result(SUCCESS, true));
        when(tasks.tradeCalendar(start, end)).thenReturn(result(FAILED, true));
        when(tasks.dailyBar(start, end, INITIAL)).thenReturn(result(PARTIAL, true));
        when(tasks.dailyBar(start, end, MANUAL)).thenReturn(result(SUCCESS, false));
        try (var out = new PrintStream(new ByteArrayOutputStream())) {
            assertEquals(0, parse("--market-data.command=security-basic").execute(tasks, out));
            for (String command : new String[]{"trade-calendar", "initial-daily-bar", "daily-bar"}) {
                assertEquals(1, parse("--market-data.command=" + command, "--market-data.start-date=2026-12-07",
                        "--market-data.end-date=2026-12-08").execute(tasks, out));
            }
        }
        verify(tasks).dailyBar(start, end, INITIAL);
        verify(tasks).dailyBar(start, end, MANUAL);
    }

    private static MarketDataCli.Request parse(String... args) {
        return MarketDataCli.parse(new DefaultApplicationArguments(args));
    }

    private static MarketDataTaskResult result(MarketDataTaskResult.Status status, boolean logFinalized) {
        return new MarketDataTaskResult(1L, status, 1, 1, 0, 0, 0, null, logFinalized);
    }
}
