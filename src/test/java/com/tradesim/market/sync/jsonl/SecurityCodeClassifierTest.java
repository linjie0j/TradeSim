package com.tradesim.market.sync.jsonl;

import static com.tradesim.market.sync.jsonl.SecurityCodeClassifier.Board.*;
import static com.tradesim.market.sync.jsonl.SecurityCodeClassifier.Exchange.*;
import static com.tradesim.market.sync.jsonl.SecurityCodeClassifier.ListingStatus.*;
import static com.tradesim.market.sync.jsonl.SecurityStState.Status.*;
import static com.tradesim.market.sync.jsonl.ValidationStatus.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

class SecurityCodeClassifierTest {

    private static final LocalDate DATE = LocalDate.of(2026, 12, 8);
    private static final String STOCK = """
            {"code":"sh.600000","code_name":"浦发银行","ipoDate":"1999-11-10","outDate":null,"type":"1","status":"1"}
            """.strip();
    private static final String DAILY = """
            {"date":"2026-12-08","code":"sh.600000","open":"10.4800","high":"10.5000","low":"10.1800",\
            "close":"10.2700","preclose":"10.4200","volume":"1","amount":"10.2700","adjustflag":"3",\
            "turn":null,"tradestatus":"1","pctChg":null,"peTTM":null,"pbMRQ":null,\
            "psTTM":null,"pcfNcfTTM":null,"isST":"0"}
            """.strip();

    private final SecurityCodeClassifier classifier = new SecurityCodeClassifier();
    private final JsonlRecordParser parser = new JsonlRecordParser();

    @TempDir
    Path temp;

    @TestFactory
    List<DynamicTest> approvedMatrix() {
        return List.of(
                dynamicTest("01 SSE 主板样本", () -> validBoards(SSE, MAIN,
                        "sh.600000", "sh.601138", "sh.603000", "sh.605001")),
                dynamicTest("02 SSE 主板边界", () -> validBoards(SSE, MAIN,
                        "sh.600999", "sh.601999", "sh.603999", "sh.605000", "sh.605999")),
                dynamicTest("03 SSE 未确认代码", () -> statuses(REJECTED, "1",
                        "sh.602000", "sh.604000", "sh.606000")),
                dynamicTest("04 SSE 科创板样本", () -> validBoards(SSE, STAR, "sh.688001")),
                dynamicTest("05 SSE 科创板边界", () -> validBoards(SSE, STAR, "sh.688000", "sh.688999")),
                dynamicTest("06 SZSE 000 主板", () -> validBoards(SZSE, MAIN, "sz.000001", "sz.000999")),
                dynamicTest("07 SZSE 未分配边界", () -> statuses(REJECTED, "1", "sz.000000", "sz.001000")),
                dynamicTest("08 SZSE 001 主板样本", () -> validBoards(SZSE, MAIN, "sz.001201")),
                dynamicTest("09 SZSE 001 主板边界", () -> validBoards(SZSE, MAIN, "sz.001200", "sz.001999")),
                dynamicTest("10 SZSE 002 主板", () -> validBoards(SZSE, MAIN, "sz.002001")),
                dynamicTest("11 SZSE 003 主板", () -> validBoards(SZSE, MAIN, "sz.003000")),
                dynamicTest("12 SZSE 004 主板", () -> validBoards(SZSE, MAIN, "sz.004000", "sz.004999")),
                dynamicTest("13 创业板 300、301、302", () -> validBoards(SZSE, CHINEXT,
                        "sz.300001", "sz.301000", "sz.302132")),
                dynamicTest("14 创业板范围边界", () -> validBoards(SZSE, CHINEXT, "sz.300000", "sz.309799")),
                dynamicTest("15 深市主板 CDR", () -> statuses(FILTERED, "1", "sz.001001", "sz.001199")),
                dynamicTest("16 创业板 CDR", () -> statuses(FILTERED, "1", "sz.309800", "sz.309999")),
                dynamicTest("17 九号公司 CDR 优先", () -> statuses(FILTERED, "1", "sh.689009")),
                dynamicTest("18 沪市 CDR 边界", () -> statuses(FILTERED, "1", "sh.689000", "sh.689999")),
                dynamicTest("19 沪深 B 股", () -> statuses(FILTERED, "1",
                        "sh.900000", "sh.900901", "sh.900999", "sz.200000", "sz.200002", "sz.209999")),
                dynamicTest("20 沪深同号", () -> {
                    var index = index(stock("sh.000001", "2"), stock("sz.000001", "1"));
                    assertEquals(FILTERED, index.get(new SecurityCodeClassifier.SecurityKey(SSE, "000001")).status());
                    assertEquals(MAIN, index.get(new SecurityCodeClassifier.SecurityKey(SZSE, "000001")).record().board());
                    assertEquals(FILTERED, daily(dailyCode("sh.000001"), index).status());
                    assertEquals(VALID, daily(dailyCode("sz.000001"), index).status());
                }),
                dynamicTest("21 ETF", () -> statuses(FILTERED, "5", "sh.510010", "sz.159391", "sh.500001", "sh.508001", "sh.519800", "sh.588001")),
                dynamicTest("22 退市转债", () ->
                        assertEquals(FILTERED, classify(retired("sh.113534", "4", "\"2025-02-17\"")).status())),
                dynamicTest("23 其他产品", () -> statuses(FILTERED, "3", "sz.001100", "sh.777777")),
                dynamicTest("24 未知和错误 JSON 类型", () -> {
                    for (String variant : List.of(",\"type\":\"9\"", ",\"type\":null", ",\"type\":\"\"",
                            ",\"type\":1", "")) {
                        assertEquals(REJECTED, classify(STOCK.replace(",\"type\":\"1\"", variant)).status(), variant);
                    }
                }),
                dynamicTest("25 格式检查优先于排除范围", () -> statuses(REJECTED, "9", "sh.689009")),
                dynamicTest("26 市场和产品冲突", () -> {
                    statuses(REJECTED, "1", "sz.600000", "sh.000001", "sz.510010", "sh.510010", "sh.113534", "sz.399001", "sz.159391", "sz.123001", "sh.508001", "sh.519800", "sh.588001");
                    statuses(REJECTED, "5", "sh.600000", "sz.600000", "sz.510010", "sh.159391");
                    statuses(REJECTED, "2", "sh.510010", "sh.113534", "sz.159391");
                }),
                dynamicTest("27 北交所和非法前缀", () -> {
                    statuses(FILTERED, "1", "bj.430047", "bj.920047", "bj.830779");
                    statuses(REJECTED, "1", "bj.600000", "xx.600000", "SH.600000", "sh.60000A");
                    statuses(REJECTED, "9", "bj.430047");
                }),
                dynamicTest("28 日线缺基础信息", () -> {
                    var result = daily(dailyCode("sz.001201"), Map.of());
                    assertEquals(REJECTED, result.status());
                    assertTrue(result.reason().contains("缺少证券基础信息"));
                }),
                dynamicTest("29 退市保留基础信息和历史日线", () -> {
                    String oldStock = retired("sz.300114", "1", "\"2025-02-17\"");
                    var security = classify(oldStock).record();
                    assertEquals(DELISTED, security.listingStatus());
                    assertEquals(LocalDate.of(2025, 2, 17), security.source().outDate());
                    assertEquals(VALID, daily(dailyCode("sz.300114").replace("2026-12-08", "2025-02-14"),
                            index(oldStock)).status());
                }),
                dynamicTest("30 证券换码按独立键保留", () -> {
                    var index = index(retired("sz.300114", "1", "\"2025-02-17\""), stock("sz.302132", "1"));
                    assertEquals(2, index.size());
                    assertEquals(DELISTED, index.get(new SecurityCodeClassifier.SecurityKey(SZSE, "300114"))
                            .record().listingStatus());
                    assertEquals(LISTED, index.get(new SecurityCodeClassifier.SecurityKey(SZSE, "302132"))
                            .record().listingStatus());
                }),
                dynamicTest("31 退市缺日期保留并告警", () -> {
                    var result = classify(retired("sh.600000", "1", "null"));
                    assertEquals(VALID, result.status());
                    assertEquals(DELISTED, result.record().listingStatus());
                    assertNull(result.record().source().outDate());
                    assertEquals("退市证券缺少 outDate", result.record().warning());
                }),
                dynamicTest("32 上市日期冲突和退市日期倒序", () -> {
                    assertEquals(REJECTED, classify(STOCK.replace("\"outDate\":null",
                            "\"outDate\":\"2025-02-17\"")).status());
                    assertEquals(REJECTED, classify(retired("sh.600000", "1", "\"1999-11-09\"")).status());
                }),
                dynamicTest("33 ST 停牌双空", () -> {
                    var result = daily(suspended("sz.002717", "1"), index(stock("sz.002717", "1")));
                    assertEquals(VALID, result.status());
                    assertTrue(result.record().source().isST());
                    assertNull(result.record().source().volume());
                    assertNull(result.record().source().amount());
                    assertEquals(0L, result.record().volume());
                    assertEquals(BigDecimal.ZERO, result.record().amount());
                    assertEquals(new SecurityStState(ST, DATE), SecurityStState.unknown().after(result));
                }),
                dynamicTest("34 正常日线更新 NORMAL", () -> {
                    var result = daily(DAILY, index(STOCK));
                    assertEquals(VALID, result.status());
                    assertFalse(result.record().source().isST());
                    assertEquals(new SecurityStState(NORMAL, DATE), SecurityStState.unknown().after(result));
                }),
                dynamicTest("35 UNKNOWN 与历史 NULL", () -> {
                    assertEquals(VALID, classify(STOCK).status());
                    var unknown = SecurityStState.unknown();
                    assertEquals(UNKNOWN, unknown.status());
                    assertNull(unknown.date());
                    var result = daily(DAILY.replace("\"isST\":\"0\"", "\"isST\":null"), index(STOCK));
                    assertEquals(VALID, result.status());
                    assertNull(result.record().source().isST());
                    assertSame(unknown, unknown.after(result));
                }),
                dynamicTest("36 旧日保护、同日修正、较新 NULL 保留", () -> {
                    var index = index(STOCK);
                    var current = new SecurityStState(NORMAL, DATE);
                    String st = DAILY.replace("\"isST\":\"0\"", "\"isST\":\"1\"");
                    var oldBar = daily(st.replace("12-08", "12-07"), index);
                    assertEquals(VALID, oldBar.status());
                    assertSame(current, current.after(oldBar));
                    var corrected = current.after(daily(st, index));
                    assertEquals(new SecurityStState(ST, DATE), corrected);
                    var unknownBar = daily(st.replace("12-08", "12-09").replace("\"isST\":\"1\"", "\"isST\":null"), index);
                    assertEquals(VALID, unknownBar.status());
                    assertSame(corrected, corrected.after(unknownBar));
                }),
                dynamicTest("37 无效日线和成交空值", () -> {
                    var index = index(STOCK);
                    var current = new SecurityStState(NORMAL, DATE);
                    String full = DAILY.replace("\"isST\":\"0\"", "\"isST\":\"1\"");
                    for (String bad : List.of(full.replace("\"open\":\"10.4800\"", "\"open\":null"),
                            full.replace("\"volume\":\"1\"", "\"volume\":null"),
                            full.replace("\"amount\":\"10.2700\"", "\"amount\":null"),
                            suspended("sh.600000", "1").replace("\"volume\":null", "\"volume\":\"1\""),
                            suspended("sh.600000", "1").replace("\"amount\":null", "\"amount\":\"1\""),
                            suspended("sh.600000", "1").replace("\"tradestatus\":\"0\"", "\"tradestatus\":\"1\""))) {
                        var result = daily(bad, index);
                        assertEquals(REJECTED, result.status(), bad);
                        assertSame(current, current.after(result));
                    }
                })
        );
    }

    @Test
    void classifiesExcludedDailyBeforeBusinessValueValidationAndUsesBasicTypeForOtherProducts() throws IOException {
        assertEquals(FILTERED, daily(dailyCode("sh.689009"), Map.of()).status());
        assertEquals(FILTERED, daily(dailyCode("bj.430047"), Map.of()).status());
        assertEquals(FILTERED, daily(dailyCode("sh.510010").replace("\"open\":\"10.4800\"", "\"open\":null"),
                index(stock("sh.510010", "5"))).status());
        assertEquals(REJECTED, daily(dailyCode("sh.510010"), index(stock("sh.510010", "1"))).status());
        assertEquals(REJECTED, daily(dailyCode("sh.510010"), Map.of()).status());
    }

    @Test
    void acceptsIdenticalDuplicatesAndRejectsAmbiguousDailyIndexMatches() throws IOException {
        assertEquals(VALID, daily(DAILY, index(STOCK, STOCK)).status());
        String conflicting = STOCK.replace("浦发银行", "冲突名称");
        var result = daily(DAILY, index(STOCK, conflicting, STOCK));
        assertEquals(REJECTED, result.status());
        assertTrue(result.reason().contains("冲突的基础信息"));
    }

    private void validBoards(SecurityCodeClassifier.Exchange exchange, SecurityCodeClassifier.Board board,
                             String... codes) throws IOException {
        for (String code : codes) {
            var result = classify(stock(code, "1"));
            assertEquals(VALID, result.status(), () -> code + " " + result.reason());
            assertEquals(board, result.record().board(), code);
            assertEquals(exchange, result.record().key().exchange(), code);
            assertEquals(code.substring(3), result.record().key().code(), code);
            assertEquals(LISTED, result.record().listingStatus(), code);
        }
    }

    private void statuses(ValidationStatus status, String type, String... codes) throws IOException {
        for (String code : codes) {
            var result = classify(stock(code, type));
            assertEquals(status, result.status(), () -> code + " " + result.reason());
        }
    }

    private RecordValidationResult<SecurityCodeClassifier.ClassifiedSecurity> classify(String json) throws IOException {
        List<RecordValidationResult<SecurityCodeClassifier.ClassifiedSecurity>> result = new ArrayList<>();
        parser.readStockBasic(write(json), line -> result.add(classifier.classifyStock(line)));
        return result.get(0);
    }

    private Map<SecurityCodeClassifier.SecurityKey, RecordValidationResult<SecurityCodeClassifier.ClassifiedSecurity>>
            index(String... json) throws IOException {
        return classifier.indexStockBasic(write(json), result -> {});
    }

    private RecordValidationResult<DailyBarValidator.TradingValues> daily(String json,
            Map<SecurityCodeClassifier.SecurityKey, RecordValidationResult<SecurityCodeClassifier.ClassifiedSecurity>>
                    index) throws IOException {
        List<RecordValidationResult<DailyBarValidator.TradingValues>> result = new ArrayList<>();
        parser.readDailyBars(write(json), line -> result.add(classifier.classifyDaily(line, index)));
        return result.get(0);
    }

    private Path write(String... json) throws IOException {
        return Files.write(Files.createTempFile(temp, "market-", ".jsonl"), List.of(json));
    }

    private static String stock(String code, String type) {
        return STOCK.replace("sh.600000", code).replace("\"type\":\"1\"", "\"type\":\"" + type + "\"");
    }

    private static String retired(String code, String type, String dateJson) {
        return stock(code, type).replace("\"status\":\"1\"", "\"status\":\"0\"")
                .replace("\"outDate\":null", "\"outDate\":" + dateJson);
    }

    private static String dailyCode(String code) {
        return DAILY.replace("sh.600000", code);
    }

    private static String suspended(String code, String st) {
        return dailyCode(code).replace("\"volume\":\"1\"", "\"volume\":null")
                .replace("\"amount\":\"10.2700\"", "\"amount\":null")
                .replace("\"tradestatus\":\"1\"", "\"tradestatus\":\"0\"")
                .replace("\"isST\":\"0\"", "\"isST\":\"" + st + "\"");
    }
}
