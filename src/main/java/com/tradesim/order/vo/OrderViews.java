package com.tradesim.order.vo;

import com.tradesim.enums.ErrorCode;
import com.tradesim.order.entity.TradeOrder;
import com.tradesim.order.service.OrderRules;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

public final class OrderViews {
    private OrderViews() {}

    public record Preview(String orderAmount, String estimatedFee, String frozenAmount,
                          String availableBalance, boolean canSubmit, Integer reasonCode,
                          String reasonMessage, String serverTime, String targetTradeDate) {}

    public record Order(String orderId, String accountId, String securityId, String side,
                        String orderType, String orderPrice, int orderQuantity, String orderAmount,
                        String estimatedFee, String frozenAmount, String status, String requestId,
                        String tradeDate, String targetTradeDate, String expireTime, String createTime, String updateTime,
                        String closeTime, String serverTime, boolean expiryPending, boolean canCancel) {}

    public record Page(long total, int page, int pageSize, List<Order> records) {}
    public record Submission(boolean created, Order order) {}

    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssXXX");

    private static String time(LocalDateTime value) {
        return value == null ? null : value.atZone(OrderRules.ZONE).format(FORMAT);
    }

    public static Preview preview(OrderRules.Quote q, BigDecimal available, ErrorCode reason, LocalDateTime now, LocalDate target) {
        return new Preview(q.amount().toPlainString(), q.fee().toPlainString(), q.reserve().toPlainString(),
                available.toPlainString(), reason == null, reason == null ? null : reason.getCode(),
                reason == null ? null : reason.getMessage(), time(now), target == null ? null : target.toString());
    }

    public static Order view(TradeOrder row, LocalDateTime now) {
        boolean pending = "PENDING".equals(row.getStatus());
        boolean due = !now.isBefore(row.getExpireTime());
        return new Order(row.getId().toString(), Long.toString(row.getAccountId()), Long.toString(row.getSecurityId()),
                row.getSide(), "LIMIT", row.getOrderPrice().toPlainString(), row.getOrderQuantity(),
                row.getOrderAmount().toPlainString(), row.getEstimatedFee().toPlainString(),
                row.getFrozenAmount().toPlainString(), row.getStatus(), row.getRequestId(),
                row.getTradeDate().toString(), java.util.Objects.toString(row.getTargetTradeDate(), null),
                time(row.getExpireTime()), time(row.getCreateTime()),
                time(row.getUpdateTime()), time(row.getCloseTime()), time(now), pending && due, pending && !due);
    }
}
