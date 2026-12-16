package com.tradesim.position.entity;

import lombok.Getter;
import lombok.Setter;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter @Setter
public class PositionT1Release {
    private Long id;
    private Long executionId;
    private Long accountId;
    private Long securityId;
    private LocalDate releaseDate;
    private long quantity;
    private String status;
    private LocalDateTime releasedAt;
    private LocalDateTime createTime;
}
