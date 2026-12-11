package com.tradesim.market.sync.jsonl;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonlRecordParserTest {

    private static final String STOCK = """
            {"code":"sh.600000","code_name":"浦发银行","ipoDate":"1999-11-10","outDate":null,"type":"1","status":"1"}
            """.strip();

    private static final String DAILY = """
            {"date":"2026-12-08","code":"sh.603213","open":"10.4800","high":"10.5000","low":"10.1800",\
            "close":"10.2700","preclose":"10.4200","volume":null,"amount":null,"adjustflag":"3",\
            "turn":null,"tradestatus":"0","pctChg":null,"peTTM":"6.607127","pbMRQ":"0.450449",\
            "psTTM":"1.902217","pcfNcfTTM":"4.776448","isST":null}
            """.strip();

    private final JsonlRecordParser parser = new JsonlRecordParser();

    @TempDir
    Path temp;

    @Test
    void isolatesMalformedLinesAndPreservesUtf8LineNumbersAndDuplicates() throws IOException {
        var results = stock(STOCK, "{", "", STOCK + " {}", STOCK);
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L), results.stream().map(JsonlRecordParser.Line::lineNumber).toList());
        assertEquals(List.of(false, true, true, true, false),
                results.stream().map(JsonlRecordParser.Line::rejected).toList());
        var first = results.get(0).record();
        assertEquals("浦发银行", first.name());
        assertNull(first.outDate());
        assertEquals(LocalDate.of(1999, 11, 10), first.ipoDate());
        assertEquals(first, results.get(4).record());
    }

    @Test
    void rejectsAbsentFieldsWrongTypesDuplicateKeysAndInvalidDatesAndCodes() throws IOException {
        var results = stock(STOCK.replace(",\"outDate\":null", ""),
                STOCK.replace("\"type\":\"1\"", "\"type\":1"),
                STOCK.replace("\"status\":\"1\"", "\"status\":\"1\",\"status\":\"0\""),
                STOCK.replace("sh.600000", "sh.123"),
                STOCK.replace("1999-11-10", "1999-02-29"),
                STOCK.replace("sh.600000", "sz.002717"));
        assertTrue(results.subList(0, 5).stream().allMatch(JsonlRecordParser.Line::rejected));
        assertEquals("sz.002717", results.get(5).record().code());
    }

    @Test
    void checksFrozenStockFieldConstraintsWithoutClassifyingBoard() throws IOException {
        var validator = new StockBasicValidator();
        var results = stock(STOCK, STOCK.replace("浦发银行", "股".repeat(65)),
                STOCK.replace("\"outDate\":null", "\"outDate\":\"1999-11-09\""));
        assertDoesNotThrow(() -> validator.validateFields(results.get(0).record()));
        assertThrows(IllegalArgumentException.class, () -> validator.validateFields(results.get(1).record()));
        assertThrows(IllegalArgumentException.class, () -> validator.validateFields(results.get(2).record()));
    }

    @Test
    void treatsMissingAndUnreadableFilesAsFileFailuresAndEmptyFileAsZeroRows() throws IOException {
        assertTrue(stock().isEmpty());
        assertThrows(NoSuchFileException.class, () -> parser.readStockBasic(temp.resolve("missing"), line -> fail()));
        assertThrows(IOException.class, () -> parser.readStockBasic(temp, line -> fail()));
    }

    @Test
    void calendarUsesSourceTradingFlagAndKeepsDuplicates() throws IOException {
        String nonTrading = "{\"calendar_date\":\"2026-12-07\",\"is_trading_day\":\"0\"}";
        String trading = "{\"calendar_date\":\"2026-12-08\",\"is_trading_day\":\"1\"}";
        LocalDate start = LocalDate.of(2026, 12, 7);
        LocalDate end = start.plusDays(1);
        var validator = new TradeCalendarValidator("CN_A", start, end);
        List<RecordValidationResult<TradeCalendarValidator.MarketCalendarDay>> results = new ArrayList<>();
        parser.readTradeCalendar(file(nonTrading, trading, nonTrading, trading.replace("12-08", "12-09"),
                trading.replace("12-08", "02-30"), "{\"calendar_date\":\"2026-12-08\"}",
                trading.replace("\"1\"", "true")), line -> results.add(validator.validate(line)));
        assertEquals(List.of(ValidationStatus.VALID, ValidationStatus.VALID, ValidationStatus.VALID,
                        ValidationStatus.REJECTED, ValidationStatus.REJECTED, ValidationStatus.REJECTED,
                        ValidationStatus.REJECTED),
                results.stream().map(RecordValidationResult::status).toList());
        assertFalse(results.get(0).record().tradingDay());
        assertTrue(results.get(1).record().tradingDay());
        assertEquals("CN_A", results.get(1).record().marketCode());
        assertEquals(results.get(0).record(), results.get(2).record());
        assertThrows(IllegalArgumentException.class, () -> new TradeCalendarValidator("SSE", start, end));
        assertThrows(IllegalArgumentException.class, () -> new TradeCalendarValidator("CN_A", end, start));
    }

    @Test
    void suspendedNullPairNormalizesOnlyTradingValuesAndPreservesUnknownSt() throws IOException {
        var record = daily(DAILY);
        var values = new DailyBarValidator().normalize(record);
        assertEquals(0, values.tradeStatus());
        assertEquals(0L, values.volume());
        assertEquals(BigDecimal.ZERO, values.amount());
        assertSame(record, values.source());
        assertNull(record.volume());
        assertNull(record.amount());
        assertNull(record.isST());
        assertEquals(new BigDecimal("10.4800"), record.open());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "1"})
    void keepsValuesForSuspendedAndTradingRowsIncludingHistoricalSt(String status) throws IOException {
        String filled = DAILY.replace("\"tradestatus\":\"0\"", "\"tradestatus\":\"" + status + "\"")
                .replace("\"volume\":null", "\"volume\":\"67675581\"")
                .replace("\"amount\":null", "\"amount\":\"696748301.5900\"")
                .replace("\"isST\":null", "\"isST\":\"" + status + "\"");
        var values = new DailyBarValidator().normalize(daily(filled));
        assertEquals(67675581L, values.volume());
        assertEquals(new BigDecimal("696748301.5900"), values.amount());
        assertEquals(status.equals("1"), values.source().isST());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"volume\":\"1\"", "\"amount\":\"1\"", "\"tradestatus\":\"1\"", "\"tradestatus\":\"2\"",
            "\"high\":\"10.0000\"", "\"low\":\"10.6000\"", "\"open\":\"0\"", "\"preclose\":\"-1\"",
            "\"open\":\"10.48001\"", "\"high\":\"100000000.0000\"", "\"pctChg\":\"10000.000000\"",
            "\"pctChg\":\"0.0000001\""
    })
    void rejectsInvalidTradingValues(String replacement) throws IOException {
        String field = replacement.substring(0, replacement.indexOf(':'));
        String input = DAILY.replaceFirst(java.util.regex.Pattern.quote(field) + ":(null|\"[^\"]*\")",
                java.util.regex.Matcher.quoteReplacement(replacement));
        DailyBarRecord record = daily(input);
        assertThrows(IllegalArgumentException.class, () -> new DailyBarValidator().normalize(record));
    }

    @Test
    void enforcesVolumeAndAmountRangesWithoutLosingPrecision() throws IOException {
        String filled = DAILY.replace("\"volume\":null", "\"volume\":\"9223372036854775807\"")
                .replace("\"amount\":null", "\"amount\":\"9999999999999999.9999\"");
        var values = new DailyBarValidator().normalize(daily(filled));
        assertEquals(Long.MAX_VALUE, values.volume());
        assertEquals(new BigDecimal("9999999999999999.9999"), values.amount());
        for (String invalid : List.of(filled.replace("9223372036854775807", "9223372036854775808"),
                filled.replace("9223372036854775807", "1.5"), filled.replace("9223372036854775807", "-1"),
                filled.replace("9999999999999999.9999", "10000000000000000.0000"),
                filled.replace("9999999999999999.9999", "1.00001"))) {
            var record = daily(invalid);
            assertThrows(IllegalArgumentException.class, () -> new DailyBarValidator().normalize(record));
        }
    }

    @Test
    void dailyRejectsBadTextTypesAndDatesWhilePreservingSubsequentValidRow() throws IOException {
        List<JsonlRecordParser.Line<DailyBarRecord>> results = new ArrayList<>();
        parser.readDailyBars(file(DAILY.replace("10.4800", "NaN"),
                DAILY.replace("\"10.4800\"", "10.48"),
                DAILY.replace("2026-12-08", "2026-13-01"),
                DAILY.replace("sh.603213", "sh.60321X"),
                DAILY.replace("\"isST\":null", "\"isST\":false"),
                DAILY.replace("\"preclose\":\"10.4200\"", "\"preclose\":\"\"")), results::add);
        assertTrue(results.subList(0, 5).stream().allMatch(JsonlRecordParser.Line::rejected));
        assertNull(results.get(5).record().preclose());
    }

    private List<JsonlRecordParser.Line<StockBasicRecord>> stock(String... lines) throws IOException {
        List<JsonlRecordParser.Line<StockBasicRecord>> results = new ArrayList<>();
        parser.readStockBasic(file(lines), results::add);
        return results;
    }

    private DailyBarRecord daily(String text) throws IOException {
        List<JsonlRecordParser.Line<DailyBarRecord>> results = new ArrayList<>();
        parser.readDailyBars(file(text), results::add);
        var line = results.get(0);
        assertFalse(line.rejected(), line.error());
        return line.record();
    }

    private Path file(String... lines) throws IOException {
        return Files.write(Files.createTempFile(temp, "market-", ".jsonl"), List.of(lines));
    }
}
