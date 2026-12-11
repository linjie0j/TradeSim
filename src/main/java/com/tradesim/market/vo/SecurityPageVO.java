package com.tradesim.market.vo;

import java.util.List;

/** Uses the shared API pagination shape without exposing the PageHelper implementation. */
public record SecurityPageVO(long total, int page, int pageSize, List<SecurityVO> records) {
}
