-- ============================================================
-- 종목별 호재/악재 (stock_catalyst) - DB Schema (MySQL)
-- 최근 뉴스를 근거로 종목마다 호재(POSITIVE)·악재(NEGATIVE)를 정리한 결과.
-- 한 행 = 호재 또는 악재 1건. 종목·기준일당 각각 최대 5건.
-- FK 미사용 (기존 프로젝트 컨벤션)
-- ============================================================
--
-- 근거 컬럼 규칙
--   - DB 뉴스 기반 (미국 종목 등): article_ids = news_article.id 배열, source_urls = NULL
--   - 웹 검색 기반 (DB에 뉴스가 없는 국내 종목): article_ids = '[]', source_urls = URL 배열
--
-- 적재 규칙
--   - (ticker, base_dt) 단위로 기존 행을 지우고 다시 넣는다.
--     같은 날 재실행하면 그 종목의 그날 데이터가 통째로 교체된다.
--   - period_from / period_to: 근거로 쓴 뉴스의 가장 이른 날짜 / 가장 늦은 날짜.
--
-- 주의: 이 테이블은 utf8mb4_0900_ai_ci, tbl_companies 등 기존 테이블은
--       utf8mb4_general_ci 라서 ticker 로 조인할 때 콜레이션을 맞춰야 한다.
--       (맞추지 않으면 ERROR 1267 Illegal mix of collations)

CREATE TABLE IF NOT EXISTS stock_catalyst (
    id             BIGINT        NOT NULL AUTO_INCREMENT,
    ticker         VARCHAR(20)   NOT NULL COMMENT '티커',
    base_dt        DATE          NOT NULL COMMENT '분석 기준일',
    catalyst_type  VARCHAR(10)   NOT NULL COMMENT 'POSITIVE=호재, NEGATIVE=악재',
    title          VARCHAR(255)  NOT NULL COMMENT '한 줄 요약',
    detail         TEXT          NULL     COMMENT '설명',
    impact         TINYINT       NOT NULL DEFAULT 2 COMMENT '영향도 1(낮음)~3(높음)',
    article_ids    JSON          NULL     COMMENT '근거 news_article.id 목록',
    source_urls    JSON          NULL     COMMENT '근거 출처 URL (웹 검색 기반 항목)',
    period_from    DATE          NULL     COMMENT '근거 뉴스 시작일',
    period_to      DATE          NULL     COMMENT '근거 뉴스 종료일',
    model          VARCHAR(100)  NULL     COMMENT '생성 모델',
    created_at     DATETIME      NULL     DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    INDEX idx_ticker_dt (ticker, base_dt),
    INDEX idx_dt_type   (base_dt, catalyst_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='뉴스 기반 종목별 호재/악재';

-- ------------------------------------------------------------
-- 조회 예시
-- ------------------------------------------------------------

-- 1. 한 종목의 최신 기준일 호재/악재 (영향도 높은 순)
-- SELECT catalyst_type, impact, title, detail, article_ids, source_urls
-- FROM stock_catalyst
-- WHERE ticker = '005930.KS'
--   AND base_dt = (SELECT MAX(base_dt) FROM stock_catalyst WHERE ticker = '005930.KS')
-- ORDER BY catalyst_type DESC, impact DESC;

-- 2. 회사명과 함께 조회 (콜레이션 맞춤)
-- SELECT s.ticker, c.company_name_ko, s.catalyst_type, s.impact, s.title
-- FROM stock_catalyst s
-- JOIN tbl_companies c ON c.ticker = s.ticker COLLATE utf8mb4_general_ci
-- WHERE s.base_dt = '2026-12-27';

-- 3. 근거 기사 펼쳐 보기 (DB 뉴스 기반 항목)
-- SELECT s.ticker, s.title, a.id, a.title AS article_title, a.url
-- FROM stock_catalyst s
-- JOIN JSON_TABLE(s.article_ids, '$[*]' COLUMNS (article_id BIGINT PATH '$')) j
-- JOIN news_article a ON a.id = j.article_id
-- WHERE s.ticker = 'NVDA';
