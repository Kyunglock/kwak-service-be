-- 사용자가 확인해 준 종목 별칭. "애플사" → AAPL 처럼 종목 마스터에 없는 표현만 쌓인다.
-- 사용자별로 둔다 — 한 사람의 잘못된 확인이 다른 사람의 답을 바꾸지 않게 한다.
CREATE TABLE IF NOT EXISTS tbl_stock_alias (
    alias_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    owner_id VARCHAR(255) COLLATE utf8mb4_bin NOT NULL,
    alias VARCHAR(100) COLLATE utf8mb4_bin NOT NULL COMMENT '조사를 뗀 대문자 표기',
    stock_cd VARCHAR(20) NOT NULL COMMENT '정식 티커 (AAPL, 005930.KS)',
    source VARCHAR(20) NOT NULL COMMENT 'USER: 사용자 확인 | ADMIN: 관리자 등록',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uq_owner_alias (owner_id, alias)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
