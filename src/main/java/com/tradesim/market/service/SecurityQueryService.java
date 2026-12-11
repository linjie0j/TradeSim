package com.tradesim.market.service;

import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.market.entity.Security;
import com.tradesim.market.entity.SecurityDailyBar;
import com.tradesim.market.mapper.SecurityDailyBarMapper;
import com.tradesim.market.mapper.SecurityMapper;
import com.tradesim.market.vo.DailyBarVO;
import com.tradesim.market.vo.SecurityPageVO;
import com.tradesim.market.vo.SecurityVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class SecurityQueryService {

    private static final int MAX_RANGE_DAYS = 366;
    private static final LocalDate MIN_DATE = LocalDate.of(1000, 1, 1);
    private static final LocalDate MAX_DATE = LocalDate.of(9999, 12, 31);
    private static final Pattern ISO_DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    private final SecurityMapper securityMapper;
    private final SecurityDailyBarMapper dailyBarMapper;

    public SecurityPageVO findOrdinaryStocks(String keyword, String exchange, String board,
                                             int pageNum, int pageSize) {
        try (Page<Security> page = PageHelper.startPage(pageNum, pageSize)) {
            // PageHelper 6.1.1 multiplies two ints when computing the offset.
            long offset = (pageNum - 1L) * pageSize;
            page.setStartRow(offset).setEndRow(offset + pageSize);
            List<Security> rows = securityMapper.findOrdinaryStocks(keyword, exchange, board);
            return new SecurityPageVO(page.getTotal(), pageNum, pageSize,
                    rows.stream().map(SecurityVO::from).toList());
        }
    }

    public SecurityVO getSecurity(long securityId) {
        return SecurityVO.from(requireSecurity(securityId));
    }

    public DailyBarVO getLatestBar(long securityId) {
        requireSecurity(securityId);
        SecurityDailyBar latest = dailyBarMapper.findLatest(securityId);
        if (latest == null) {
            throw new BusinessException(ErrorCode.DAILY_BAR_NOT_FOUND);
        }
        return DailyBarVO.from(latest);
    }

    public List<DailyBarVO> getDailyBars(long securityId, String[] startDate, String[] endDate) {
        requireSecurity(securityId);
        LocalDate start = parseDate(startDate);
        LocalDate end = parseDate(endDate);

        if (start == null && end == null) {
            SecurityDailyBar latest = dailyBarMapper.findLatest(securityId);
            if (latest == null) {
                return List.of();
            }
            end = latest.getTradeDate();
        }

        if (start == null) {
            start = end.minusDays(MAX_RANGE_DAYS - 1L);
            if (start.isBefore(MIN_DATE)) {
                start = MIN_DATE;
            }
        } else if (end == null) {
            end = start.plusDays(MAX_RANGE_DAYS - 1L);
            if (end.isAfter(MAX_DATE)) {
                end = MAX_DATE;
            }
        }

        if (start.isAfter(end)) {
            throw new BusinessException(ErrorCode.INVALID_MARKET_DATE_RANGE);
        }
        if (ChronoUnit.DAYS.between(start, end) >= MAX_RANGE_DAYS) {
            throw new BusinessException(ErrorCode.MARKET_DATE_RANGE_TOO_WIDE);
        }
        return dailyBarMapper.findInRange(securityId, start, end).stream().map(DailyBarVO::from).toList();
    }

    private Security requireSecurity(long securityId) {
        Security security = securityMapper.findById(securityId);
        if (security == null) {
            throw new BusinessException(ErrorCode.SECURITY_NOT_FOUND);
        }
        return security;
    }

    private static LocalDate parseDate(String[] values) {
        if (values == null) {
            return null;
        }
        if (values.length == 1 && ISO_DATE.matcher(values[0]).matches()) {
            try {
                LocalDate date = LocalDate.parse(values[0]);
                if (!date.isBefore(MIN_DATE)) {
                    return date;
                }
            } catch (DateTimeParseException exception) {
                throw new BusinessException(ErrorCode.INVALID_MARKET_DATE, exception);
            }
        }
        throw new BusinessException(ErrorCode.INVALID_MARKET_DATE);
    }
}
