CREATE TABLE IF NOT EXISTS tbl_portfolio_briefing (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    portfolio_id BIGINT NOT NULL,
    owner_id VARCHAR(255) COLLATE utf8mb4_bin NOT NULL,
    snapshot_json JSON NOT NULL,
    fingerprint BINARY(32) NOT NULL,
    saved_at DATETIME NOT NULL,
    UNIQUE KEY uq_snapshot (portfolio_id, owner_id, fingerprint),
    KEY ix_history (portfolio_id, owner_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
