package com.tradesim.market.sync.jsonl;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.tradesim.market.sync.jsonl.RecordValidationResult.filtered;
import static com.tradesim.market.sync.jsonl.RecordValidationResult.rejected;
import static com.tradesim.market.sync.jsonl.RecordValidationResult.valid;

/** 确认证券和日线的业务范围，不访问数据库。 */
public final class SecurityCodeClassifier {

    private static final Pattern SOURCE_CODE = Pattern.compile("(sh|sz|bj)\\.([0-9]{6})");
    private static final Set<String> STOCK_TYPES = Set.of("1", "2", "3", "4", "5");
    private static final Set<Integer> SSE_MAIN = Set.of(600, 601, 603, 605);
    private static final Set<Integer> SSE_ETF = Set.of(500, 501, 502, 505, 506, 508, 510, 511, 512, 513, 515, 516, 517, 518, 519, 526,
            530, 551, 560, 561, 562, 563, 565, 566, 567, 581, 587, 588, 589);
    private static final Set<Integer> SSE_CONVERTIBLE = Set.of(110, 113);
    private static final Set<Integer> SZSE_CONVERTIBLE = Set.of(123, 127, 128);
    private static final String CONFLICTING_BASIC = "同一证券键存在冲突的基础信息";

    private final StockBasicValidator stockValidator = new StockBasicValidator();
    private final DailyBarValidator dailyValidator = new DailyBarValidator();

    public enum Exchange { SSE, SZSE, BSE }

    public enum Board { MAIN, STAR, CHINEXT }

    public enum ListingStatus { LISTED, DELISTED }

    public record SecurityKey(Exchange exchange, String code) {
    }

    public record ClassifiedSecurity(SecurityKey key, Board board, ListingStatus listingStatus,
                                     StockBasicRecord source, String warning) {
    }

    public RecordValidationResult<ClassifiedSecurity> classifyStock(JsonlRecordParser.Line<StockBasicRecord> line) {
        long number = line.lineNumber();
        if (line.rejected()) {
            return rejected(number, line.error());
        }
        StockBasicRecord source = line.record();
        SecurityKey key = key(source.code());
        if (key == null) {
            return rejected(number, "code 格式或交易所前缀无效");
        }
        String type = source.type();
        if (type == null || !STOCK_TYPES.contains(type)) {
            return rejected(number, "type 须为字符串 1、2、3、4 或 5");
        }
        RecordValidationResult<ClassifiedSecurity> exclusion = explicitExclusion(number, key);
        if (exclusion != null) {
            return exclusion;
        }

        int code = Integer.parseInt(key.code());
        Board board = board(key.exchange(), code);
        String knownType = board == null ? knownNonStockType(key.exchange(), code) : "1";
        if (knownType != null && !knownType.equals(type)) {
            return rejected(number, "type 与本市场已确认的代码产品类别冲突");
        }
        if (knownType == null && belongsToOtherMarket(key.exchange(), code)) {
            return rejected(number, "交易所前缀与已确认的代码区间冲突");
        }
        if (!"1".equals(type)) {
            return filtered(number, "非目标产品 type=" + type);
        }
        if (board == null) {
            return rejected(number, "无法确认普通 A 股代码区间");
        }

        try {
            stockValidator.validateFields(source);
            ListingStatus status = switch (source.status() == null ? "" : source.status()) {
                case "1" -> ListingStatus.LISTED;
                case "0" -> ListingStatus.DELISTED;
                default -> throw new IllegalArgumentException("status 须为字符串 0 或 1");
            };
            if (status == ListingStatus.LISTED && source.outDate() != null) {
                return rejected(number, "上市证券的 outDate 必须为空");
            }
            String warning = status == ListingStatus.DELISTED && source.outDate() == null
                    ? "退市证券缺少 outDate" : null;
            return valid(number, new ClassifiedSecurity(key, board, status, source, warning));
        } catch (IllegalArgumentException error) {
            return rejected(number, error.getMessage());
        }
    }

    /** 每行都上报。重复键的记录结论冲突时，日线索引拒绝使用该键。 */
    public Map<SecurityKey, RecordValidationResult<ClassifiedSecurity>> indexStockBasic(
            Path path, Consumer<RecordValidationResult<ClassifiedSecurity>> consumer) throws IOException {
        Map<SecurityKey, RecordValidationResult<ClassifiedSecurity>> index = new HashMap<>();
        new JsonlRecordParser().readStockBasic(path, line -> {
            var result = classifyStock(line);
            consumer.accept(result);
            if (!line.rejected()) {
                SecurityKey key = key(line.record().code());
                if (key != null) {
                    index.merge(key, result, SecurityCodeClassifier::merge);
                }
            }
        });
        return Map.copyOf(index);
    }

    public RecordValidationResult<DailyBarValidator.TradingValues> classifyDaily(
            JsonlRecordParser.Line<DailyBarRecord> line,
            Map<SecurityKey, RecordValidationResult<ClassifiedSecurity>> stockIndex) {
        long number = line.lineNumber();
        if (line.rejected()) {
            return rejected(number, line.error());
        }
        SecurityKey key = key(line.record().code());
        if (key == null) {
            return rejected(number, "code 格式或交易所前缀无效");
        }
        RecordValidationResult<DailyBarValidator.TradingValues> exclusion = explicitExclusion(number, key);
        if (exclusion != null) {
            return exclusion;
        }
        var basic = stockIndex.get(key);
        if (basic == null) {
            return rejected(number, "缺少证券基础信息，无法确认日线产品类型");
        }
        return switch (basic.status()) {
            case FILTERED -> filtered(number, basic.reason());
            case REJECTED -> rejected(number, "证券基础信息未通过分类：" + basic.reason());
            case VALID -> validateDaily(number, line.record());
        };
    }

    /** The database supplies the previously classified identity. This path never infers an SDK type. */
    public RecordValidationResult<IdentifiedDailyBar> classifyDailyWithSecurity(
            JsonlRecordParser.Line<DailyBarRecord> line, Function<SecurityKey, StoredSecurity> lookup) {
        long number = line.lineNumber();
        if (line.rejected()) {
            return rejected(number, line.error());
        }
        SecurityKey key = key(line.record().code());
        if (key == null) {
            return rejected(number, "code 格式或交易所前缀无效");
        }
        RecordValidationResult<IdentifiedDailyBar> exclusion = explicitExclusion(number, key);
        if (exclusion != null) {
            return exclusion;
        }
        int code = Integer.parseInt(key.code());
        Board expected = board(key.exchange(), code);
        if (expected == null) {
            return knownNonStockType(key.exchange(), code) != null
                    ? filtered(number, "代码段属于已知非目标产品")
                    : rejected(number, "无法确认本市场普通 A 股代码区间");
        }
        StoredSecurity stored = lookup.apply(key);
        if (stored == null) {
            return rejected(number, "缺少已持久化的证券基础信息");
        }
        if (!expected.name().equals(stored.board()) || !"STOCK".equals(stored.securityType())) {
            return rejected(number, "证券主数据与已确认的代码产品类别冲突");
        }
        var result = validateDaily(number, line.record());
        if (result.status() == ValidationStatus.REJECTED) {
            return rejected(number, result.reason());
        }
        return valid(number, new IdentifiedDailyBar(stored.id(), result.record()));
    }

    public record StoredSecurity(long id, String board, String securityType) {
    }

    public record IdentifiedDailyBar(long securityId, DailyBarValidator.TradingValues tradingValues) {
    }

    private RecordValidationResult<DailyBarValidator.TradingValues> validateDaily(long number, DailyBarRecord record) {
        try {
            return valid(number, dailyValidator.normalize(record));
        } catch (IllegalArgumentException error) {
            return rejected(number, error.getMessage());
        }
    }

    private static RecordValidationResult<ClassifiedSecurity> merge(
            RecordValidationResult<ClassifiedSecurity> first, RecordValidationResult<ClassifiedSecurity> next) {
        if (first.status() == next.status() && Objects.equals(first.record(), next.record())
                && Objects.equals(first.reason(), next.reason())) {
            return first;
        }
        return rejected(first.lineNumber(), CONFLICTING_BASIC);
    }

    private static SecurityKey key(String code) {
        if (code == null) {
            return null;
        }
        var matcher = SOURCE_CODE.matcher(code);
        if (!matcher.matches()) {
            return null;
        }
        Exchange exchange = switch (matcher.group(1)) {
            case "sh" -> Exchange.SSE;
            case "sz" -> Exchange.SZSE;
            case "bj" -> Exchange.BSE;
            default -> throw new IllegalStateException("未知交易所前缀");
        };
        return new SecurityKey(exchange, matcher.group(2));
    }

    private static <T> RecordValidationResult<T> explicitExclusion(long number, SecurityKey key) {
        int code = Integer.parseInt(key.code());
        if (key.exchange() == Exchange.BSE) {
            // 北交所 920 专属号段及官方新旧代码对照表中的已核实旧码。
            return code / 1_000 == 920 || LegacyBseCodes.CODES.contains(key.code())
                    ? filtered(number, "北交所证券") : rejected(number, "无法确认北交所证券代码");
        }
        String excluded = excludedProduct(key.exchange(), code);
        return excluded == null ? null : filtered(number, excluded);
    }

    private static String excludedProduct(Exchange exchange, int code) {
        if (exchange == Exchange.SSE) {
            if (code / 1_000 == 689) {
                return "存托凭证";
            }
            return code / 1_000 == 900 ? "B 股" : null;
        }
        if (in(code, 1001, 1199) || in(code, 309800, 309999)) {
            return "存托凭证";
        }
        return in(code, 200000, 209999) ? "B 股" : null;
    }

    private static Board board(Exchange exchange, int code) {
        if (exchange == Exchange.SSE) {
            if (SSE_MAIN.contains(code / 1_000)) {
                return Board.MAIN;
            }
            return code / 1_000 == 688 ? Board.STAR : null;
        }
        if (in(code, 1, 999) || in(code, 1200, 4999)) {
            return Board.MAIN;
        }
        return in(code, 300000, 309799) ? Board.CHINEXT : null;
    }

    private static String knownNonStockType(Exchange exchange, int code) {
        int prefix = code / 1_000;
        if (exchange == Exchange.SSE) {
            if (prefix == 0) {
                return "2";
            }
            if (SSE_CONVERTIBLE.contains(prefix) || in(code, 111000, 111499) || in(code, 118000, 118699)) {
                return "4";
            }
            if (SSE_ETF.contains(prefix) || in(code, 511000, 511599) || in(code, 520500, 520999)) {
                return "5";
            }
        } else {
            if (prefix == 399) {
                return "2";
            }
            if ((prefix == 158 || prefix == 159) && code != 159900) {
                return "5";
            }
            if (SZSE_CONVERTIBLE.contains(prefix) || in(code, 121000, 121499)) {
                return "4";
            }
        }
        return null;
    }

    private static boolean belongsToOtherMarket(Exchange exchange, int code) {
        Exchange other = exchange == Exchange.SSE ? Exchange.SZSE : Exchange.SSE;
        return code / 1_000 == 920 || board(other, code) != null || excludedProduct(other, code) != null
                || knownNonStockType(other, code) != null;
    }

    private static boolean in(int value, int first, int last) {
        return value >= first && value <= last;
    }

    private static class LegacyBseCodes {
        private static final Set<String> CODES = readCodes();

        private static Set<String> readCodes() {
            String resource = "/market-data/bse-legacy-stock-codes.txt";
            try (var stream = Objects.requireNonNull(SecurityCodeClassifier.class.getResourceAsStream(resource),
                    "缺少北交所旧证券代码资源");
                 var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                return reader.lines().collect(Collectors.toUnmodifiableSet());
            } catch (IOException error) {
                throw new UncheckedIOException("无法读取北交所旧证券代码资源", error);
            }
        }
    }
}
