package com.tradesim.market.sync.process;

import java.nio.file.Path;
import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "tradesim.market-data")
public class MarketDataProcessProperties {

    private String pythonExecutable = "python";
    private Path workingDirectory = Path.of("scripts/market-data");
    private Path scriptPath = Path.of("baostock_collector.py");
    private Path outputDirectory = Path.of("data/market-data");
    private Path logDirectory = Path.of("logs/market-data");
    private Duration processTimeout = Duration.ofMinutes(5);
}
