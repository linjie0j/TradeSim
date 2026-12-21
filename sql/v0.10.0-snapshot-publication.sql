-- Apply once after portfolio-constraints. All timestamps on the lease use DB local time.
ALTER TABLE portfolio_snapshot_run
 ADD heartbeat_at DATETIME(6) NULL,
 ADD CONSTRAINT chk_run_terminal CHECK (status IN ('COMPLETE','PARTIAL','FAILED') OR finished_at IS NULL);

ALTER TABLE account_asset_snapshot
 ADD daily_estimated TINYINT NOT NULL DEFAULT 0,
 ADD cumulative_estimated TINYINT NOT NULL DEFAULT 0,
 ADD CONSTRAINT chk_return_quality CHECK (daily_estimated IN (0,1) AND cumulative_estimated IN (0,1)
   AND daily_estimated <= cumulative_estimated AND (daily_estimated=0 OR daily_return IS NOT NULL)
   AND (cumulative_estimated=0 OR cumulative_return IS NOT NULL));

CREATE TABLE portfolio_snapshot_batch (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 account_id BIGINT NOT NULL,
 parent_batch_id BIGINT NULL,
 parent_key BIGINT GENERATED ALWAYS AS (COALESCE(parent_batch_id,0)) STORED,
 run_id BIGINT NOT NULL,
 fencing_token BIGINT UNSIGNED NOT NULL,
 start_date DATE NOT NULL,
 end_date DATE NOT NULL,
 input_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 calculation_version VARCHAR(32) NOT NULL,
 expected_count INT UNSIGNED NOT NULL,
 completed_count INT UNSIGNED NOT NULL DEFAULT 0,
 status VARCHAR(12) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'BUILDING',
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 published_at DATETIME(6) NULL,
 UNIQUE KEY uk_batch_owner(id,account_id),
 UNIQUE KEY uk_batch_state(id,account_id,status),
 UNIQUE KEY uk_batch_input(account_id,parent_key,input_digest),
 FOREIGN KEY (account_id) REFERENCES trade_account(id),
 FOREIGN KEY (parent_batch_id,account_id) REFERENCES portfolio_snapshot_batch(id,account_id),
 FOREIGN KEY (run_id) REFERENCES portfolio_snapshot_run(id),
 CHECK (fencing_token>0 AND start_date<=end_date AND expected_count>0 AND completed_count<=expected_count),
 CHECK ((status='BUILDING' AND published_at IS NULL) OR
        (status='PUBLISHED' AND published_at IS NOT NULL AND completed_count=expected_count))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE portfolio_snapshot_batch_item (
 batch_id BIGINT NOT NULL,
 account_id BIGINT NOT NULL,
 valuation_date DATE NOT NULL,
 snapshot_id BIGINT NOT NULL,
 day_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 PRIMARY KEY(batch_id,valuation_date),
 FOREIGN KEY (batch_id,account_id) REFERENCES portfolio_snapshot_batch(id,account_id),
 FOREIGN KEY (snapshot_id,account_id,valuation_date) REFERENCES account_asset_snapshot(id,account_id,valuation_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE portfolio_snapshot_pointer (
 account_id BIGINT NOT NULL PRIMARY KEY,
 active_batch_id BIGINT NOT NULL,
 version BIGINT UNSIGNED NOT NULL,
 status VARCHAR(12) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'PUBLISHED',
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
 CHECK (status='PUBLISHED' AND version>0),
 FOREIGN KEY (active_batch_id,account_id,status) REFERENCES portfolio_snapshot_batch(id,account_id,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
