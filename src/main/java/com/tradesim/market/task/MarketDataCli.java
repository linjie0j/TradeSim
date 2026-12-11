package com.tradesim.market.task;

import com.tradesim.market.service.MarketDataTaskResult;
import com.tradesim.market.service.MarketDataTaskService;
import org.springframework.boot.ApplicationArguments;

import java.io.PrintStream;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;

import static com.tradesim.market.service.MarketDataTaskResult.Status.SUCCESS;
import static com.tradesim.market.service.MarketDataTaskResult.Trigger.INITIAL;
import static com.tradesim.market.service.MarketDataTaskResult.Trigger.MANUAL;

public final class MarketDataCli {

    private static final String COMMAND = "market-data.command";
    private static final String START = "market-data.start-date";
    private static final String END = "market-data.end-date";
    private static final Set<String> OPTIONS = Set.of(COMMAND, START, END);

    private MarketDataCli() {
    }

    public static Request parse(ApplicationArguments args) {
        for (String name : args.getOptionNames()) {
            if (name.startsWith("market-data.") && !OPTIONS.contains(name)) {
                throw new IllegalArgumentException("存在不支持的 market-data 命令参数");
            }
        }
        if (!args.containsOption(COMMAND)) {
            if (args.containsOption(START) || args.containsOption(END)) {
                throw new IllegalArgumentException("需要 market-data.command");
            }
            return null;
        }
        String command = single(args, COMMAND);
        return switch (command) {
            case "security-basic" -> {
                if (args.containsOption(START) || args.containsOption(END)) {
                    throw new IllegalArgumentException("security-basic 不接收日期参数");
                }
                yield new Request(command, null, null);
            }
            case "trade-calendar", "daily-bar", "initial-daily-bar" -> {
                LocalDate start = date(args, START);
                LocalDate end = date(args, END);
                if (start.isAfter(end)) {
                    throw new IllegalArgumentException("起始日期不得晚于结束日期");
                }
                yield new Request(command, start, end);
            }
            default -> throw new IllegalArgumentException("未知的 market-data.command");
        };
    }

    private static String single(ApplicationArguments args, String name) {
        var values = args.getOptionValues(name);
        if (values == null || values.size() != 1 || values.get(0).isBlank()) {
            throw new IllegalArgumentException("需要且仅允许一个 " + name);
        }
        return values.get(0);
    }

    private static LocalDate date(ApplicationArguments args, String name) {
        var value = single(args, name);
        try {
            if (value.matches("[1-9][0-9]{3}-[0-9]{2}-[0-9]{2}")) {
                return LocalDate.parse(value);
            }
        } catch (DateTimeParseException error) {
            throw new IllegalArgumentException(name + " 日期无效，使用 YYYY-MM-DD");
        }
        throw new IllegalArgumentException(name + " 日期无效，使用 YYYY-MM-DD");
    }

    public record Request(String command, LocalDate start, LocalDate end) {
        public int execute(MarketDataTaskService service, PrintStream out) {
            MarketDataTaskResult result = switch (command) {
                case "security-basic" -> service.securityBasic();
                case "trade-calendar" -> service.tradeCalendar(start, end);
                case "daily-bar" -> service.dailyBar(start, end, MANUAL);
                case "initial-daily-bar" -> service.dailyBar(start, end, INITIAL);
                default -> throw new IllegalStateException("未识别的同步命令");
            };
            if (result.skipped()) {
                out.println("同步已跳过：" + result.errorSummary());
                return 1;
            }
            out.printf("同步日志 ID=%d 状态=%s 源=%d 导入=%d 拒绝=%d 过滤=%d 日志已结束=%s%n",
                    result.logId(), result.status(), result.sourceRecordCount(), result.importedCount(),
                    result.rejectedCount(), result.filteredCount(), result.logFinalized());
            if (result.errorSummary() != null) {
                out.println(result.errorSummary());
            }
            return result.status() == SUCCESS && result.logFinalized() ? 0 : 1;
        }
    }
}
