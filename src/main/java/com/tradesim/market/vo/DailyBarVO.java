package com.tradesim.market.vo;

import com.tradesim.market.entity.SecurityDailyBar;

import java.math.BigDecimal;
import java.time.LocalDate;

public record DailyBarVO(String securityId, LocalDate tradeDate, String openPrice, String highPrice,
                         String lowPrice, String closePrice, String preClosePrice, String changeAmount,
                         String changePercent, String volume, String amount, String turnoverRate,
                         int tradeStatus, Boolean isSt) {

    public static DailyBarVO from(SecurityDailyBar bar) {
        BigDecimal preClose = bar.getPreClosePrice();
        BigDecimal change = preClose == null ? null : bar.getClosePrice().subtract(preClose);
        Integer st = bar.getIsSt();

        // The frozen schema does not store turnover, so the API reports it as unavailable.
        return new DailyBarVO(bar.getSecurityId().toString(), bar.getTradeDate(),
                decimal(bar.getOpenPrice()), decimal(bar.getHighPrice()), decimal(bar.getLowPrice()),
                decimal(bar.getClosePrice()), decimal(preClose), decimal(change), decimal(bar.getChangePercent()),
                bar.getVolume().toString(), decimal(bar.getAmount()), null, bar.getTradeStatus(),
                st == null ? null : st == 1);
    }

    private static String decimal(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }
}
