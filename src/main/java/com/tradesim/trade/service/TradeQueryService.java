package com.tradesim.trade.service;

import com.tradesim.pojo.PortfolioQuery;
import org.springframework.transaction.annotation.*;
import com.tradesim.account.mapper.AccountMapper;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.trade.mapper.TradeQueryMapper;
import com.tradesim.trade.vo.TradePage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.time.LocalDate;

@Service
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
@RequiredArgsConstructor
public class TradeQueryService {
    private final AccountMapper accounts;
    private final TradeQueryMapper trades;
    public TradePage list(long userId,int page,int pageSize,Long securityId,LocalDate start,LocalDate end,String side){
        var account=accounts.findByUserId(userId);
        if(account==null) throw new BusinessException(ErrorCode.ACCOUNT_NOT_FOUND);
        var rows = PortfolioQuery.fetch(page,pageSize,()->trades.find(account.getId(),securityId,start,end,side));
        return new TradePage(rows.getTotal(),page,pageSize,java.util.List.copyOf(rows));
    }
}
