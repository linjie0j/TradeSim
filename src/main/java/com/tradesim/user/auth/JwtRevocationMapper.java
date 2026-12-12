package com.tradesim.user.auth;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface JwtRevocationMapper {

    @Select("SELECT EXISTS(SELECT 1 FROM auth_jwt_revocation WHERE jti = #{jti})")
    boolean isRevoked(String jti);

    @Insert("""
            INSERT INTO auth_jwt_revocation (jti, expires_at, revoked_at)
            VALUES (#{jti}, #{expiresAt}, UNIX_TIMESTAMP())
            ON DUPLICATE KEY UPDATE jti = jti
            """)
    void revoke(@Param("jti") String jti, @Param("expiresAt") long expiresAt);
}
