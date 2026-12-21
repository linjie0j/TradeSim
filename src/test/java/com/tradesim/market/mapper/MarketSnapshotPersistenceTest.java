package com.tradesim.market.mapper;

import com.tradesim.market.entity.MarketDataEntityMapping;
import com.tradesim.market.entity.MarketTradeCalendar;
import com.tradesim.market.entity.Security;
import com.tradesim.market.entity.SecurityDailyBar;
import com.tradesim.market.sync.jsonl.DailyBarValidator.TradingValues;
import com.tradesim.market.sync.jsonl.JsonlRecordParser;
import com.tradesim.market.sync.jsonl.RecordValidationResult;
import com.tradesim.market.sync.jsonl.SecurityCodeClassifier;
import com.tradesim.market.sync.jsonl.SecurityCodeClassifier.ClassifiedSecurity;
import com.tradesim.market.sync.jsonl.SecurityStState;
import com.tradesim.market.sync.jsonl.TradeCalendarValidator;
import com.tradesim.market.sync.jsonl.ValidationStatus;
import com.tradesim.testing.IsolatedDatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static com.tradesim.market.sync.jsonl.ValidationStatus.FILTERED;
import static com.tradesim.market.sync.jsonl.ValidationStatus.VALID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

@IsolatedDatabaseTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfSystemProperty(named = "tradesim.market-data.snapshot", matches = ".+")
@Transactional
class MarketSnapshotPersistenceTest {

    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    private static final LocalDate DATE = LocalDate.of(2026, 12, 8);
    private static final String MARKET = "CN_A";
    private static final Set<String> SUSPENDED = Set.of("sh.603213", "sh.603778", "sh.688496", "sz.002717");

    @Autowired SecurityMapper securities;
    @Autowired SecurityDailyBarMapper bars;
    @Autowired MarketTradeCalendarMapper calendar;
    @Autowired JdbcTemplate jdbc;

    @Test
    void importsAndReimportsEntireSnapshotWithoutChangingIdentityOrBusinessData() throws Exception {
        Path root = Path.of(System.getProperty("tradesim.market-data.snapshot"));
        Snapshot source = readSnapshot(root);
        long[] baseline = counts();
        verifyNoNaturalKeyCollisions(source);

        Persisted first = importAndCompare(source);
        assertImportedCounts(baseline);
        verifyDistributionsAndExceptions(source, first);

        // V4.1 timestamps have whole-second precision.
        Thread.sleep(1100);
        Persisted second = importAndCompare(readSnapshot(root));
        assertImportedCounts(baseline);
        assertRepeat(first, second);
        System.out.printf("SNAPSHOT rows verified in rollback-only test transaction (each pass): securities=%d calendar=%d daily=%d%n",
                second.securities().size(), second.days().size(), second.bars().size());
    }

    private Snapshot readSnapshot(Path root) throws IOException {
        var parser = new JsonlRecordParser();
        var classifier = new SecurityCodeClassifier();
        var stockCounts = new EnumMap<ValidationStatus, Integer>(ValidationStatus.class);
        var dayCounts = new EnumMap<ValidationStatus, Integer>(ValidationStatus.class);
        var barCounts = new EnumMap<ValidationStatus, Integer>(ValidationStatus.class);
        Map<String, ClassifiedSecurity> stocks = new LinkedHashMap<>();
        Map<LocalDate, TradeCalendarValidator.MarketCalendarDay> days = new LinkedHashMap<>();
        Map<String, TradingValues> daily = new LinkedHashMap<>();
        var index = classifier.indexStockBasic(root.resolve("stock_basic.jsonl"), result -> {
            stockCounts.merge(result.status(), 1, Integer::sum);
            if (result.status() == VALID) {
                var value = result.record();
                assertNull(stocks.put(value.source().code(), value));
            }
        });
        var validator = new TradeCalendarValidator(MARKET, START, DATE);
        parser.readTradeCalendar(root.resolve("trade_calendar_2026-01-01_2026-12-08.jsonl"), line -> {
            var result = validator.validate(line);
            dayCounts.merge(result.status(), 1, Integer::sum);
            assertEquals(VALID, result.status(), result.reason());
            var value = result.record();
            assertNull(days.put(value.calendarDate(), value));
        });
        parser.readDailyBars(root.resolve("daily/daily_bar_2026-12-08.jsonl"), line -> {
            var result = classifier.classifyDaily(line, index);
            barCounts.merge(result.status(), 1, Integer::sum);
            if (result.status() == FILTERED) {
                assertEquals("sh.689009", line.record().code());
            } else {
                assertEquals(VALID, result.status(), result.reason());
                var value = result.record();
                assertEquals(DATE, value.source().date());
                assertTrue(stocks.containsKey(value.source().code()));
                assertNull(daily.put(value.source().code(), value));
            }
        });
        assertEquals(Map.of(VALID, 5567, FILTERED, 3512), stockCounts);
        assertEquals(Map.of(VALID, 342), dayCounts);
        assertEquals(Map.of(VALID, 5224, FILTERED, 1), barCounts);
        System.out.printf("SOURCE stock=%s calendar=%s daily=%s%n", stockCounts, dayCounts, barCounts);
        return new Snapshot(stocks, days, daily);
    }

    private void verifyNoNaturalKeyCollisions(Snapshot source) {
        assertEquals("REPEATABLE-READ", jdbc.queryForObject("SELECT @@session.transaction_isolation", String.class),
                "自然键预检依赖 InnoDB 锁定读与间隙锁");
        var existing = jdbc.queryForList("SELECT exchange, code FROM security FOR UPDATE");
        var proposed = source.stocks().values().stream().map(stock -> stock.key().exchange() + "/" + stock.key().code())
                .collect(Collectors.toSet());
        var collisions = existing.stream().map(row -> row.get("exchange") + "/" + row.get("code"))
                .filter(proposed::contains).toList();
        assertTrue(collisions.isEmpty(), () -> "证券自然键冲突：" + collisions);
        assertTrue(jdbc.queryForList("""
                SELECT calendar_date FROM market_trade_calendar
                WHERE market_code = ? AND calendar_date BETWEEN ? AND ? FOR UPDATE
                """, MARKET, START, DATE).isEmpty(), "日历自然键冲突");
        // The verified foreign key precludes a bar for a stock that does not yet exist.
        System.out.printf("PREFLIGHT existing securities=%d stock/calendar collisions=0%n", existing.size());
    }

    private Persisted importAndCompare(Snapshot source) {
        Map<String, Long> ids = new HashMap<>();
        source.stocks().forEach((sourceCode, value) -> {
            var entity = MarketDataEntityMapping.toSecurity(value);
            securities.upsert(entity);
            Long id = securities.findIdByExchangeAndCode(entity.getExchange(), entity.getCode());
            assertNotNull(id, sourceCode);
            ids.put(sourceCode, id);
        });
        source.days().values().forEach(value -> calendar.upsert(MarketDataEntityMapping.toCalendar(value)));
        source.bars().forEach((code, value) -> {
            long id = ids.get(code);
            bars.upsert(MarketDataEntityMapping.toDailyBar(id, value));
            var st = SecurityStState.unknown().after(
                    RecordValidationResult.valid(1, value));
            if (st.date() != null) {
                securities.updateStStatus(id, st.status().name(), st.date());
            }
        });

        Map<String, Security> storedStocks = new HashMap<>();
        source.stocks().forEach((code, value) -> {
            var expected = MarketDataEntityMapping.toSecurity(value);
            expected.setId(ids.get(code));
            var trading = source.bars().get(code);
            var st = trading == null ? SecurityStState.unknown() : SecurityStState.unknown()
                    .after(RecordValidationResult.valid(1, trading));
            expected.setCurrentStStatus(st.status().name());
            expected.setStStatusDate(st.date());
            var actual = securities.findByExchangeAndCode(expected.getExchange(), expected.getCode());
            assertThat(actual).as(code).usingRecursiveComparison()
                    .ignoringFields("createTime", "updateTime", "lastSyncTime").isEqualTo(expected);
            assertNotNull(actual.getCreateTime(), code);
            storedStocks.put(code, actual);
        });
        Map<LocalDate, MarketTradeCalendar> storedDays = new HashMap<>();
        source.days().forEach((date, value) -> {
            var actual = calendar.findByKey(MARKET, date);
            assertThat(actual).as(date.toString()).usingRecursiveComparison()
                    .ignoringFields("createTime", "updateTime", "lastSyncTime")
                    .isEqualTo(MarketDataEntityMapping.toCalendar(value));
            assertNotNull(actual.getCreateTime());
            storedDays.put(date, actual);
        });
        Map<String, SecurityDailyBar> storedBars = new HashMap<>();
        source.bars().forEach((code, value) -> {
            long id = ids.get(code);
            var actual = bars.findByKey(id, DATE);
            assertThat(actual).as(code).usingRecursiveComparison()
                    .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                    .ignoringFields("createTime", "updateTime")
                    .isEqualTo(MarketDataEntityMapping.toDailyBar(id, value));
            assertNotNull(actual.getCreateTime(), code);
            assertEquals(4, actual.getAmount().scale(), code);
            assertEquals(4, actual.getOpenPrice().scale(), code);
            if (actual.getChangePercent() != null) {
                assertEquals(6, actual.getChangePercent().scale(), code);
            }
            storedBars.put(code, actual);
        });
        assertEquals(storedStocks.size(), Set.copyOf(ids.values()).size());
        return new Persisted(storedStocks, storedDays, storedBars);
    }

    private void assertImportedCounts(long[] baseline) {
        assertArrayEquals(new long[]{baseline[0] + 5567, baseline[1] + 342, baseline[2] + 5224, baseline[3]}, counts());
        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*) FROM security_daily_bar b LEFT JOIN security s ON s.id = b.security_id
                WHERE s.id IS NULL
                """, Long.class));
        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT exchange, code FROM security GROUP BY exchange, code HAVING COUNT(*) > 1
                ) duplicates
                """, Long.class));
    }

    private long[] counts() {
        return jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM security), (SELECT COUNT(*) FROM market_trade_calendar),
                       (SELECT COUNT(*) FROM security_daily_bar), (SELECT COUNT(*) FROM market_sync_log)
                """, (row, index) -> new long[]{row.getLong(1), row.getLong(2), row.getLong(3), row.getLong(4)});
    }

    private void verifyDistributionsAndExceptions(Snapshot source, Persisted stored) {
        var stockRows = stored.securities().values();
        var boards = stockRows.stream().collect(Collectors.groupingBy(
                row -> row.getExchange() + " " + row.getBoard(), Collectors.counting()));
        var listings = stockRows.stream().collect(Collectors.groupingBy(Security::getListingStatus, Collectors.counting()));
        var st = stockRows.stream().collect(Collectors.groupingBy(Security::getCurrentStStatus, Collectors.counting()));
        assertEquals(Map.of("SSE MAIN", 1846L, "SSE STAR", 622L, "SZSE MAIN", 1644L, "SZSE CHINEXT", 1455L), boards);
        assertEquals(Map.of("LISTED", 5222L, "DELISTED", 345L), listings);
        assertEquals(Map.of("NORMAL", 5032L, "ST", 192L, "UNKNOWN", 343L), st);
        var dayFlags = stored.days().values().stream().collect(
                Collectors.groupingBy(MarketTradeCalendar::getIsTradingDay, Collectors.counting()));
        assertEquals(Map.of(1, 225L, 0, 117L), dayFlags);
        assertEquals(0, stored.bars().values().stream().filter(row -> row.getIsSt() == null).count());
        var dailySt = stored.bars().values().stream().collect(
                Collectors.groupingBy(SecurityDailyBar::getIsSt, Collectors.counting()));
        assertEquals(Map.of(0, 5032L, 1, 192L), dailySt);
        var suspended = stored.bars().entrySet().stream().filter(entry -> entry.getValue().getTradeStatus() == 0)
                .map(Map.Entry::getKey).collect(Collectors.toSet());
        assertEquals(SUSPENDED, suspended);
        for (String code : SUSPENDED.stream().sorted().toList()) {
            var row = stored.bars().get(code);
            assertNull(source.bars().get(code).source().volume());
            assertNull(source.bars().get(code).source().amount());
            assertEquals(0L, row.getVolume());
            assertEquals(new BigDecimal("0.0000"), row.getAmount());
            System.out.printf("SUSPENDED %s tradeStatus=%d isST=%s volume=%d amount=%s preclose=%s change=%s%n",
                    code, row.getTradeStatus(), row.getIsSt(), row.getVolume(), row.getAmount(),
                    row.getPreClosePrice(), row.getChangePercent());
        }
        assertNull(securities.findByExchangeAndCode("SSE", "689009"));
        System.out.printf("DATABASE boards=%s listings=%s calendar=%s dailyST=%s currentST=%s%n",
                boards, listings, dayFlags, dailySt, st);
        var delistedWithBar = selectCodes(stored, code ->
                "DELISTED".equals(stored.securities().get(code).getListingStatus()) && stored.bars().containsKey(code));
        var listedWithoutBar = selectCodes(stored, code ->
                "LISTED".equals(stored.securities().get(code).getListingStatus()) && !stored.bars().containsKey(code));
        var beforeListing = selectCodes(stored, code -> {
            var date = stored.securities().get(code).getListDate();
            return stored.bars().containsKey(code) && date != null && DATE.isBefore(date);
        });
        var afterDelisting = selectCodes(stored, code -> {
            var date = stored.securities().get(code).getDelistDate();
            return stored.bars().containsKey(code) && date != null && DATE.isAfter(date);
        });
        var onDelisting = selectCodes(stored, code -> stored.bars().containsKey(code)
                && DATE.equals(stored.securities().get(code).getDelistDate()));
        System.out.printf("DIFFERENCES delistedWithBar=%s listedWithoutBar=%s beforeListing=%s afterDelisting=%s onDelisting=%s%n",
                delistedWithBar, listedWithoutBar, beforeListing, afterDelisting, onDelisting);
        assertEquals(stored.bars().size() - listings.get("LISTED"), delistedWithBar.size() - listedWithoutBar.size());
        var oldCode = stored.securities().get("sz.300114");
        var newCode = stored.securities().get("sz.302132");
        assertNotEquals(oldCode.getId(), newCode.getId());
        System.out.printf("IDENTITY old=%d/%s/%s/%s new=%d/%s/%s/%s%n", oldCode.getId(), oldCode.getListingStatus(),
                oldCode.getListDate(), oldCode.getDelistDate(), newCode.getId(), newCode.getListingStatus(),
                newCode.getListDate(), newCode.getDelistDate());
    }

    private static List<String> selectCodes(Persisted stored, Predicate<String> predicate) {
        return stored.securities().keySet().stream().filter(predicate).sorted().map(code -> {
            var value = stored.securities().get(code);
            return code + "/" + value.getName() + "/" + value.getListDate() + "/" + value.getDelistDate();
        }).toList();
    }

    private static void assertRepeat(Persisted first, Persisted second) {
        assertEquals(first.securities().keySet(), second.securities().keySet());
        assertEquals(first.days().keySet(), second.days().keySet());
        assertThat(second.bars()).usingRecursiveComparison().isEqualTo(first.bars());
        second.securities().forEach((code, row) -> {
            var before = first.securities().get(code);
            assertThat(row).as(code).usingRecursiveComparison().ignoringFields("lastSyncTime", "updateTime")
                    .isEqualTo(before);
            assertTrue(row.getLastSyncTime().isAfter(before.getLastSyncTime()), code);
            assertEquals(row.getLastSyncTime(), row.getUpdateTime(), code);
        });
        second.days().forEach((date, row) -> {
            var before = first.days().get(date);
            assertThat(row).as(date.toString()).usingRecursiveComparison().ignoringFields("lastSyncTime", "updateTime")
                    .isEqualTo(before);
            assertTrue(row.getLastSyncTime().isAfter(before.getLastSyncTime()), date.toString());
            assertEquals(row.getLastSyncTime(), row.getUpdateTime(), date.toString());
        });
        System.out.println("REPEAT IDs, business values, all create times and daily update times unchanged; stock/calendar sync and update times advanced");
    }

    private record Snapshot(Map<String, ClassifiedSecurity> stocks,
                            Map<LocalDate, TradeCalendarValidator.MarketCalendarDay> days,
                            Map<String, TradingValues> bars) {
    }

    private record Persisted(Map<String, Security> securities, Map<LocalDate, MarketTradeCalendar> days,
                             Map<String, SecurityDailyBar> bars) {
    }
}
