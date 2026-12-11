package com.tradesim.market.entity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
public class Security {

    private Long id;
    private String code;
    private String name;
    private String exchange;
    private String board;
    private String securityType;
    private String listingStatus;
    private String currentStStatus;
    private LocalDate stStatusDate;
    private LocalDate listDate;
    private LocalDate delistDate;
    private String dataSource;
    private LocalDateTime lastSyncTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
