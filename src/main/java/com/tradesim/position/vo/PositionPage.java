package com.tradesim.position.vo;

import java.util.List;
public record PositionPage(long total, int page, int pageSize, List<PositionView> records) {}
