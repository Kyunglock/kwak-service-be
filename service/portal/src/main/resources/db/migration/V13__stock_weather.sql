-- Apply manually before deploying portal. NULL active keys allow multiple finished forecasts.
CREATE TABLE tbl_stock_weather (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 player_key VARCHAR(200) NOT NULL,
 guest VARCHAR(60),
 ticker VARCHAR(32) NOT NULL,
 direction VARCHAR(4) NOT NULL,
 start_day DATE NOT NULL,
 target_day DATE NOT NULL,
 evidence VARCHAR(2000) NOT NULL,
 created_at DATETIME(6) NOT NULL,
 base_day DATE,
 base_price DECIMAL(24,8),
 base_index DECIMAL(24,8),
 quote_day DATE,
 price DECIMAL(24,8),
 index_value DECIMAL(24,8),
 finished_at DATETIME(6),
 reason VARCHAR(500),
 active_ticker VARCHAR(32) GENERATED ALWAYS AS (IF(finished_at IS NULL,ticker,NULL)) STORED,
 UNIQUE KEY uq_weather_active (player_key, active_ticker),
 KEY ix_weather_due (finished_at, target_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
