package com.tradesim.market.sync.jsonl;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.function.Consumer;
import java.util.function.Function;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class JsonlRecordParser {

    private final JsonMapper mapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build();

    /** 解析成功表示可进行后续校验。文件读取失败直接抛出 IOException。 */
    public record Line<T>(long lineNumber, T record, String error) {

        public boolean rejected() {
            return error != null;
        }
    }

    public void readStockBasic(Path path, Consumer<Line<StockBasicRecord>> consumer) throws IOException {
        read(path, JsonlRecordParser::stock, consumer);
    }

    public void readTradeCalendar(Path path, Consumer<Line<TradeCalendarRecord>> consumer) throws IOException {
        read(path, JsonlRecordParser::calendar, consumer);
    }

    public void readDailyBars(Path path, Consumer<Line<DailyBarRecord>> consumer) throws IOException {
        read(path, JsonlRecordParser::daily, consumer);
    }

    private <T> void read(Path path, Function<JsonNode, T> decode, Consumer<Line<T>> consumer) throws IOException {
        try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            long number = 0;
            String text;
            while (true) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedIOException("读取 JSONL 时线程被中断");
                }
                text = reader.readLine();
                if (text == null) {
                    return;
                }
                consumer.accept(parse(++number, text, decode));
            }
        }
    }

    private <T> Line<T> parse(long number, String text, Function<JsonNode, T> decode) {
        try {
            JsonNode object = mapper.readTree(text);
            if (object == null || !object.isObject()) {
                return new Line<>(number, null, "每行必须是单个 JSON 对象");
            }
            return new Line<>(number, decode.apply(object), null);
        } catch (JacksonException error) {
            String message = error.getOriginalMessage();
            return new Line<>(number, null, "JSON 无效：" + message.substring(0, Math.min(240, message.length())));
        } catch (IllegalArgumentException error) {
            return new Line<>(number, null, error.getMessage());
        }
    }

    private static StockBasicRecord stock(JsonNode object) {
        return new StockBasicRecord(code(object), required(object, "code_name"),
                date(object, "ipoDate", true), date(object, "outDate", true), required(object, "type"),
                flag(object, "status", false) ? "1" : "0");
    }

    private static TradeCalendarRecord calendar(JsonNode object) {
        return new TradeCalendarRecord(date(object, "calendar_date", false), flag(object, "is_trading_day", false));
    }

    private static DailyBarRecord daily(JsonNode object) {
        return new DailyBarRecord(date(object, "date", false), code(object), decimal(object, "open"),
                decimal(object, "high"), decimal(object, "low"), decimal(object, "close"),
                decimal(object, "preclose"), decimal(object, "volume"), decimal(object, "amount"),
                required(object, "adjustflag"), decimal(object, "turn"), required(object, "tradestatus"),
                decimal(object, "pctChg"), decimal(object, "peTTM"), decimal(object, "pbMRQ"),
                decimal(object, "psTTM"), decimal(object, "pcfNcfTTM"), flag(object, "isST", true));
    }

    private static String code(JsonNode object) {
        String code = required(object, "code");
        if (!code.matches("[a-z]{2}\\.[0-9]{6}")) {
            throw invalid("code", "须符合 BaoStock 两字母前缀和六位数字格式");
        }
        return code;
    }

    private static LocalDate date(JsonNode object, String field, boolean nullable) {
        String raw = nullable ? text(object, field) : required(object, field);
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            if (raw.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                LocalDate date = LocalDate.parse(raw);
                if (date.getYear() >= 1000) {
                    return date;
                }
            }
        } catch (DateTimeParseException ignored) {
            // Use a field-specific error for both invalid formats and invalid dates.
        }
        throw invalid(field, "须为 MySQL DATE 范围内有效的 YYYY-MM-DD");
    }

    private static BigDecimal decimal(JsonNode object, String field) {
        String raw = text(object, field);
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(raw);
        } catch (NumberFormatException error) {
            throw invalid(field, "须为有效的十进制数字");
        }
    }

    private static Boolean flag(JsonNode object, String field, boolean nullable) {
        String raw = nullable ? text(object, field) : required(object, field);
        if (raw == null) {
            return null;
        }
        return switch (raw) {
            case "0" -> false;
            case "1" -> true;
            default -> throw invalid(field, "须为字符串 0 或 1");
        };
    }

    private static String required(JsonNode object, String field) {
        String value = text(object, field);
        if (value == null || value.isBlank()) {
            throw invalid(field, "不能为空");
        }
        return value;
    }

    private static String text(JsonNode object, String field) {
        JsonNode value = object.get(field);
        if (value == null) {
            throw invalid(field, "缺少字段");
        }
        if (value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw invalid(field, "须为 JSON 字符串或 null");
        }
        return value.asString();
    }

    private static IllegalArgumentException invalid(String field, String reason) {
        return new IllegalArgumentException(field + " " + reason);
    }
}
