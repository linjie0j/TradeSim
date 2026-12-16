package com.tradesim.position.service;

import com.tradesim.pojo.PortfolioQuery;
import org.springframework.transaction.annotation.*;
import com.tradesim.account.entity.TradeAccount;
import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.position.mapper.PositionQueryMapper;
import com.tradesim.position.vo.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.math.RoundingMode;

@Service
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
@RequiredArgsConstructor
public class PositionQueryService {
    private final AccountMapper accounts;
    private final PositionQueryMapper positions;

    public PositionPage list(long userId, int page, int pageSize, Long securityId) {
        TradeAccount account = accounts.findByUserId(userId);
        if (account == null) throw new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND);
        var rows = PortfolioQuery.fetch(page,pageSize,()->positions.find(account.getId(),securityId));
        rows.forEach(row -> row.setAverageCost(row.getCostAmount().divide(
                java.math.BigDecimal.valueOf(row.getTotalQuantity()),4,RoundingMode.HALF_UP)));
        return new PositionPage(rows.getTotal(),page,pageSize,java.util.List.copyOf(rows));
    }

    public PositionView detail(long userId, long securityId) {
        PositionPage page = list(userId, 1, 1, securityId);
        if (page.records().isEmpty()) throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        return page.records().get(0);
    }
}
