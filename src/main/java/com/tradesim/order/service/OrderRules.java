package com.tradesim.order.service;

import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.market.entity.MarketTradeCalendar;
import com.tradesim.market.entity.Security;
import com.tradesim.order.entity.TradeOrder;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.regex.Pattern;

import static com.tradesim.enums.ErrorCode.*;

public final class OrderRules {
    private OrderRules() {}
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Pattern PRICE = Pattern.compile("(0|[1-9][0-9]{0,6})([.][0-9]{1,2})?");
    private static final Pattern UUID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    public record Input(long securityId, BigDecimal price, int quantity, boolean sell) {
        public Input(long securityId, BigDecimal price, int quantity) {
            this(securityId,price,quantity,false);
        }
        public String side() { return sell ? "SELL" : "BUY"; }
        public Input {
            check(securityId > 0, INVALID_SECURITY_ID);
            check(price != null && price.scale() >= 0 && price.scale() <= 2 && price.signum() > 0
                    && price.compareTo(new BigDecimal("9997000.89")) <= 0, INVALID_ORDER_PRICE);
            price = price.setScale(2);
            check(quantity >= (sell ? 1 : 100) && quantity <= 1_000_000, INVALID_ORDER_QUANTITY);
        }

        public boolean matches(TradeOrder row) {
            return side().equals(row.getSide()) && row.getSecurityId() == securityId && row.getOrderPrice().compareTo(price) == 0
                    && row.getOrderQuantity() == quantity;
        }
    }

    public static Input input(String security, String price, int quantity) {
        return input(security,price,quantity,false);
    }

    public static Input input(String security, String price, int quantity, boolean sell) {
        long id = id(security, INVALID_SECURITY_ID);
        check(price != null && PRICE.matcher(price).matches(), INVALID_ORDER_PRICE);
        return new Input(id, new BigDecimal(price), quantity,sell);
    }

    public static long id(String value, ErrorCode error) {
        check(value != null && value.matches("[1-9][0-9]{0,18}"), error);
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw new BusinessException(error);
        }
    }

    static void validateKey(String key) {
        check(key != null && UUID.matcher(key).matches(), VALIDATION_FAILED);
    }

    public record Quote(BigDecimal amount, BigDecimal fee, BigDecimal reserve) {}

    public static Quote calculate(Input input, Security stock) {
        check(!input.sell(), VALIDATION_FAILED);
        return calculate(input,stock,null);
    }

    static Quote calculate(Input input, Security stock, com.tradesim.position.entity.TradePosition position) {
        check(stock != null, SECURITY_NOT_FOUND);
        int q = input.quantity();
        boolean legal = switch (stock.getExchange() + "/" + stock.getBoard()) {
            case "SSE/MAIN", "SZSE/MAIN" -> q % 100 == 0;
            case "SZSE/CHINEXT" -> q % 100 == 0 && q <= 300_000;
            case "SSE/STAR" -> q >= 200 && q <= 100_000;
            default -> throw new BusinessException(ORDER_INELIGIBLE);
        };
        int minimum = "STAR".equals(stock.getBoard()) ? 200 : 100;
        boolean oddLot = input.sell() && q < minimum && position != null
                && position.getTotalQuantity()==q && position.getAvailableQuantity()==q
                && position.getFrozenQuantity()==0 && position.getT1LockedQuantity()==0;
        check(legal || oddLot, INVALID_ORDER_QUANTITY);
        BigDecimal amount = input.price().multiply(BigDecimal.valueOf(q));
        BigDecimal fee = commission(amount);
        if (input.sell()) return new Quote(amount,fee,new BigDecimal("0.00"));
        BigDecimal total = amount.add(fee);
        check(total.compareTo(new BigDecimal("1000000000.00")) <= 0, RESERVE_LIMIT);
        return new Quote(amount, fee, total);
    }

    static BigDecimal commission(BigDecimal amount) {
        return amount.multiply(new BigDecimal("0.0003"))
                .max(new BigDecimal("5.00")).setScale(2, RoundingMode.UP);
    }

    static ErrorCode reason(Security stock, MarketTradeCalendar day, LocalDateTime now,
                            BigDecimal available, Quote quote) {
        if (!"STOCK".equals(stock.getSecurityType()) || !"LISTED".equals(stock.getListingStatus())
                || !"NORMAL".equals(stock.getCurrentStStatus())) return ORDER_INELIGIBLE;
        if (day == null) return MISSING_CALENDAR;
        if (!day.getCalendarDate().equals(now.toLocalDate())) return OUTSIDE_SESSION;
        if (!Integer.valueOf(1).equals(day.getIsTradingDay())) return NOT_TRADING_DAY;
        int minute = now.getHour() * 60 + now.getMinute();
        if (!(minute >= 570 && minute < 690 || minute >= 780 && minute < 900)) return OUTSIDE_SESSION;
        return available.compareTo(quote.reserve()) < 0 ? INSUFFICIENT_BALANCE : null;
    }

    public static void check(boolean ok, ErrorCode error) {
        if (!ok) throw new BusinessException(error);
    }
}
