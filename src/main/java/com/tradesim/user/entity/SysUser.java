
package com.tradesim.user.entity;

import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 系统用户实体类，对应 sys_user 表。
 */
@Getter
@Setter
@NoArgsConstructor
public class SysUser {

    private Long id;

    private String username;

    private String passwordHash;

    private int tokenVersion;

    private String role;

    private String status;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
