-- Run once in the verified target schema, with stop-on-error enabled.
-- Each DDL commits independently. Inspect partial installations before resuming.
ALTER TABLE sys_user
    ADD COLUMN token_version INT NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_sys_user_token_version CHECK (token_version >= 0);

CREATE TABLE user_watchlist_item (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    security_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_watchlist_user_security (user_id, security_id),
    KEY idx_watchlist_security (security_id),
    CONSTRAINT fk_watchlist_user FOREIGN KEY (user_id)
        REFERENCES sys_user (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_watchlist_security FOREIGN KEY (security_id)
        REFERENCES security (id) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB;
