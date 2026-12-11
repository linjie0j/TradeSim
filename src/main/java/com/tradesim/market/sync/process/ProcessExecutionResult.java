package com.tradesim.market.sync.process;

import java.nio.file.Path;
import java.time.Duration;

public record ProcessExecutionResult(int exitCode, Path logFile, Duration duration) {

    public boolean succeeded() {
        return exitCode == 0;
    }
}
