package com.tradesim.watchlist.service;

import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import com.tradesim.enums.ErrorCode;
import com.tradesim.exception.BusinessException;
import com.tradesim.market.entity.Security;
import com.tradesim.market.vo.SecurityPageVO;
import com.tradesim.market.vo.SecurityVO;
import com.tradesim.watchlist.mapper.WatchlistMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WatchlistService {
    private final WatchlistMapper mapper;

    @Transactional
    public void add(long userId, long securityId) {
        Boolean eligible = mapper.eligible(securityId);
        if (eligible == null) {
            throw new BusinessException(ErrorCode.SECURITY_NOT_FOUND);
        }
        if (!eligible) {
            throw new BusinessException(ErrorCode.SECURITY_NOT_ELIGIBLE);
        }
        mapper.add(userId, securityId);
    }

    public void remove(long userId, long securityId) {
        mapper.remove(userId, securityId);
    }

    public boolean contains(long userId, long securityId) {
        return mapper.contains(userId, securityId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SecurityPageVO list(long userId, int pageNum, int pageSize) {
        try (Page<Security> page = PageHelper.startPage(pageNum, pageSize)) {
            long offset = (pageNum - 1L) * pageSize;
            page.setStartRow(offset).setEndRow(offset + pageSize);
            var records = mapper.list(userId).stream().map(SecurityVO::from).toList();
            return new SecurityPageVO(page.getTotal(), pageNum, pageSize, records);
        }
    }
}
