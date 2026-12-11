package com.tradesim.market.vo;

import com.tradesim.market.entity.Security;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

public record SecurityVO(String securityId, String code, String name, String exchange, String board,
                         String listingStatus, String currentStStatus, LocalDate listDate,
                         LocalDate delistDate, LocalDate stStatusDate, String lastSyncTime) {

    private static final ZoneOffset DATABASE_OFFSET = ZoneOffset.ofHours(8);
    private static final DateTimeFormatter API_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssXXX");

    public static SecurityVO from(Security security) {
        return new SecurityVO(security.getId().toString(), security.getCode(), security.getName(),
                security.getExchange(), security.getBoard(), security.getListingStatus(),
                security.getCurrentStStatus(), security.getListDate(), security.getDelistDate(),
                security.getStStatusDate(), API_TIME.format(security.getLastSyncTime().atOffset(DATABASE_OFFSET)));
    }
}
