package com.tradesim.market.sync.jsonl;

import static com.tradesim.market.sync.jsonl.ValidationStatus.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfSystemProperty(named = "tradesim.market-data.snapshot", matches = ".+")
class MarketDataSnapshotTest {

    private static final LocalDate TRADING_DATE = LocalDate.of(2026, 12, 8);
    private static final Set<String> SUSPENDED = Set.of("sh.603213", "sh.603778", "sh.688496", "sz.002717");
    private static final String SNAPSHOT = "tradesim.market-data.snapshot";

    private final Path root = Path.of(System.getProperty(SNAPSHOT));
    private final JsonlRecordParser parser = new JsonlRecordParser();
    private final SecurityCodeClassifier classifier = new SecurityCodeClassifier();

    @Test
    void verifiesFullStockAndDailySnapshot() throws IOException {
        List<String> rawStocks = Files.readAllLines(root.resolve("stock_basic.jsonl"));
        Path dailyPath = root.resolve("daily/daily_bar_2026-12-08.jsonl");
        List<String> rawDaily = Files.readAllLines(dailyPath);
        var mapper = JsonMapper.builder().build();
        Map<ValidationStatus, Integer> stockCounts = new EnumMap<>(ValidationStatus.class);
        Map<ValidationStatus, Integer> dailyCounts = new EnumMap<>(ValidationStatus.class);
        Map<String, Integer> boardCounts = new TreeMap<>();
        Map<String, Integer> listingCounts = new TreeMap<>();
        Map<String, Integer> reasons = new TreeMap<>();
        Map<String, Integer> dailyFlags = new TreeMap<>();
        Set<String> suspendedCodes = new HashSet<>();
        Set<String> validatedSampleCodes = new HashSet<>();
        Map<String, Integer> differences = new TreeMap<>();

        var index = classifier.indexStockBasic(root.resolve("stock_basic.jsonl"), result -> {
            stockCounts.merge(result.status(), 1, Integer::sum);
            String raw = rawStocks.get(Math.toIntExact(result.lineNumber() - 1));
            JsonNode json = mapper.readTree(raw);
            String sourceCode = json.get("code").asString();
            String baselineBoard = baselineBoard(json);
            String actualBoard = null;
            if (result.status() == VALID) {
                var row = result.record();
                actualBoard = row.key().exchange() + " " + row.board();
                boardCounts.merge(actualBoard, 1, Integer::sum);
                listingCounts.merge(row.listingStatus().name(), 1, Integer::sum);
                if (row.warning() != null) {
                    reasons.merge("WARNING " + row.warning(), 1, Integer::sum);
                    System.out.println("STOCK WARNING " + sourceCode + " " + row.warning() + " " + raw);
                }
                validatedSampleCodes.add(sourceCode);
            } else {
                reasons.merge(result.status() + " " + result.reason(), 1, Integer::sum);
            }
            if (!java.util.Objects.equals(baselineBoard, actualBoard) || result.status() == REJECTED) {
                differences.merge("stock", 1, Integer::sum);
                System.out.printf("STOCK DIFFERENCE %s baseline=%s actual=%s status=%s reason=%s raw=%s%n",
                        sourceCode, baselineBoard, actualBoard, result.status(), result.reason(), raw);
            }
        });

        parser.readDailyBars(dailyPath, line -> {
            var result = classifier.classifyDaily(line, index);
            dailyCounts.merge(result.status(), 1, Integer::sum);
            if (result.status() != VALID) {
                reasons.merge("DAILY " + result.status() + " " + result.reason(), 1, Integer::sum);
                System.out.printf("DAILY %s %s raw=%s%n", result.status(), result.reason(),
                        rawDaily.get(Math.toIntExact(result.lineNumber() - 1)));
                return;
            }
            var values = result.record();
            var source = values.source();
            assertEquals(TRADING_DATE, source.date());
            dailyFlags.merge("tradestatus=" + values.tradeStatus() + ", isST=" + source.isST(), 1, Integer::sum);
            if (values.tradeStatus() == 0) {
                suspendedCodes.add(source.code());
                assertNull(source.volume());
                assertNull(source.amount());
                assertNull(source.turn());
                assertNull(source.pctChg());
                assertEquals(0, values.volume());
                assertEquals(BigDecimal.ZERO, values.amount());
                assertSame(line.record(), source);
                System.out.printf("DAILY SUSPENDED %s isST=%s sourceVolume=%s sourceAmount=%s normalized=%d/%s%n",
                        source.code(), source.isST(), source.volume(), source.amount(), values.volume(), values.amount());
            }
        });

        System.out.println("STOCK counts=" + stockCounts + " boards=" + boardCounts + " listing=" + listingCounts);
        System.out.println("DAILY counts=" + dailyCounts + " flags=" + dailyFlags);
        System.out.println("REASONS " + reasons + " BASELINE DIFFERENCES " + differences);

        assertEquals(9_079, rawStocks.size());
        assertEquals(9_079, count(stockCounts));
        assertEquals(9_079, index.size());
        assertEquals(FILTERED, index.get(new SecurityCodeClassifier.SecurityKey(
                SecurityCodeClassifier.Exchange.SSE, "689009")).status());
        assertEquals(FILTERED, index.get(new SecurityCodeClassifier.SecurityKey(
                SecurityCodeClassifier.Exchange.SSE, "000001")).status());
        assertEquals(5_225, rawDaily.size());
        assertEquals(5_225, count(dailyCounts));
        assertEquals(SUSPENDED, suspendedCodes);
        assertTrue(validatedSampleCodes.containsAll(List.of("sh.600000", "sh.601138", "sh.603000", "sh.605001",
                "sh.688001", "sz.000001", "sz.001201", "sz.002001", "sz.003000", "sz.300001", "sz.301000",
                "sz.300114", "sz.302132")));
    }

    @Test
    void revalidatesNaturalDayCalendar() throws IOException {
        Path path = root.resolve("trade_calendar_2026-01-01_2026-12-08.jsonl");
        LocalDate start = LocalDate.of(2026, 1, 1);
        var validator = new TradeCalendarValidator("CN_A", start, TRADING_DATE);
        Map<Boolean, Integer> flags = new HashMap<>();
        Set<LocalDate> dates = new HashSet<>();
        parser.readTradeCalendar(path, line -> {
            var result = validator.validate(line);
            assertEquals(VALID, result.status(), result.reason());
            assertTrue(dates.add(result.record().calendarDate()));
            flags.merge(result.record().tradingDay(), 1, Integer::sum);
        });
        assertEquals(342, dates.size());
        assertTrue(start.datesUntil(TRADING_DATE.plusDays(1)).allMatch(dates::contains));
        System.out.println("CALENDAR rows=" + dates.size() + " flags=" + flags);
    }

    private static int count(Map<ValidationStatus, Integer> counts) {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }

    private static String baselineBoard(JsonNode json) {
        if (!"1".equals(json.get("type").asString())) {
            return null;
        }
        String code = json.get("code").asString();
        if (code.matches("sh\\.(600|601|603|605)\\d{3}")) {
            return "SSE MAIN";
        }
        if (code.matches("sh\\.688\\d{3}")) {
            return "SSE STAR";
        }
        if (code.matches("sz\\.(000(?!000)\\d{3}|001[2-9]\\d{2}|00[2-4]\\d{3})")) {
            return "SZSE MAIN";
        }
        return code.matches("sz\\.30[0-8]\\d{3}|sz\\.309[0-7]\\d{2}") ? "SZSE CHINEXT" : null;
    }
}
