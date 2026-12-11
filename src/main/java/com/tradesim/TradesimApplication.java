package com.tradesim;

import com.tradesim.market.service.MarketDataTaskService;
import com.tradesim.market.task.MarketDataCli;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

@SpringBootApplication
public class TradesimApplication {

    public static void main(String[] args) {
        MarketDataCli.Request command;
        try {
            command = MarketDataCli.parse(new DefaultApplicationArguments(args));
        } catch (IllegalArgumentException error) {
            System.err.println("同步参数错误：" + error.getMessage());
            System.exit(2);
            return;
        }
        if (command == null) {
            SpringApplication.run(TradesimApplication.class, args);
        } else {
            System.exit(runCommand(command, args));
        }
    }

    private static int runCommand(MarketDataCli.Request command, String[] args) {
        var app = new SpringApplication(TradesimApplication.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        app.addInitializers(context -> context.getEnvironment().getPropertySources().addFirst(
                new MapPropertySource("marketDataCli", Map.of("tradesim.market-data.scheduler.enabled", "false"))));
        try (var context = app.run(args)) {
            return command.execute(context.getBean(MarketDataTaskService.class), System.out);
        } catch (RuntimeException error) {
            System.err.println("同步任务无法启动或创建日志：" + error.getClass().getSimpleName());
            return 1;
        }
    }

}
