-- Select the target schema explicitly before applying. Validate in trade_sim_test first.
CREATE TABLE IF NOT EXISTS auth_jwt_revocation (
    jti CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    expires_at BIGINT NOT NULL COMMENT 'JWT expiry, Unix seconds in UTC',
    revoked_at BIGINT NOT NULL COMMENT 'First revocation, Unix seconds in UTC',
    PRIMARY KEY (jti),
    KEY idx_auth_jwt_revocation_expires_at (expires_at)
) ENGINE=InnoDB COMMENT='Revoked JWT IDs';
