ALTER TABLE security_daily_bar
  ADD COLUMN adjustment_flag CHAR(1) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT 'BaoStock 1 后复权 2 前复权 3 不复权 NULL 未核实',
  ADD CONSTRAINT chk_bar_adjustment_v010 CHECK (adjustment_flag IS NULL OR adjustment_flag IN ('1','2','3'));
