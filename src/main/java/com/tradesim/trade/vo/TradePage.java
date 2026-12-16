package com.tradesim.trade.vo;
import java.util.List;
public record TradePage(long total, int page, int pageSize, List<TradeView> records) {}
