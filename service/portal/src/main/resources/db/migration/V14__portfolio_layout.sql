CREATE TABLE IF NOT EXISTS tbl_portfolio_layout (
    portfolio_id BIGINT NOT NULL,
    owner_id VARCHAR(255) COLLATE utf8mb4_bin NOT NULL,
    layout_json JSON NOT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (portfolio_id, owner_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
