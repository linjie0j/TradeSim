package com.tradesim.market.sync.process;

import java.nio.file.Path;

public class MarketDataProcessException extends RuntimeException {

    public enum Reason {
        INVALID_CONFIGURATION, PREPARATION_FAILED, START_FAILED, TIMEOUT, INTERRUPTED
    }

    private final Reason reason;
    private final Path logFile;

    MarketDataProcessException(Reason reason, String message, Path logFile, Throwable cause) {
        super(message, cause);
        this.reason = reason;
        this.logFile = logFile;
    }

    public Reason getReason() {
        return reason;
    }

    // May be null for errors occurring before the log file is created.
    public Path getLogFile() {
        return logFile;
    }
}
