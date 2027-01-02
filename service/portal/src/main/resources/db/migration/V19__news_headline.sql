-- 일일 헤드라인과 예상 질문·답변 (#77)
-- 헤드라인은 기사의 속성이 아니라 그날의 편집 결과라 news_article 과 분리한다. 기사 원문은 article_id 로 조인한다.
-- headline_date, as_of 는 KST. created_at/updated_at 은 다른 테이블과 같이 DB 서버 시각(UTC)이다.

CREATE TABLE IF NOT EXISTS news_headline (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  headline_date DATE         NOT NULL COMMENT '헤드라인 날짜(KST)',
  rank_no       TINYINT      NOT NULL COMMENT '노출 순서(1부터)',
  article_id    BIGINT       NOT NULL COMMENT '대표 기사 news_article.id',
  market        VARCHAR(10)  NOT NULL COMMENT 'KR | US | GLOBAL',
  display_title VARCHAR(200) NOT NULL COMMENT '화면용 한국어 제목',
  summary       TEXT         NOT NULL COMMENT '요약',
  reason        VARCHAR(300) DEFAULT NULL COMMENT '선정 이유(내부용)',
  selected_by   VARCHAR(20)  NOT NULL COMMENT 'CLAUDE | RULE | LLM | ADMIN',
  created_at    DATETIME     DEFAULT CURRENT_TIMESTAMP,
  updated_at    DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uq_date_rank (headline_date, rank_no),
  UNIQUE KEY uq_date_article (headline_date, article_id),
  KEY idx_article (article_id),
  CONSTRAINT news_headline_chk_1 CHECK (market IN ('KR', 'US', 'GLOBAL'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='하루 한 번 뽑는 시장 전체 주요 뉴스';

CREATE TABLE IF NOT EXISTS news_headline_question (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  headline_id   BIGINT       NOT NULL COMMENT 'news_headline.id',
  sort_no       TINYINT      NOT NULL COMMENT '헤드라인 안에서의 순서(1부터)',
  question      VARCHAR(300) NOT NULL,
  answer        TEXT         DEFAULT NULL,
  answer_status VARCHAR(12)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING=답 없음, ANSWERED=근거로 확인, PARTIAL=전망이거나 일부만 확인',
  article_ids   JSON         DEFAULT NULL COMMENT '근거 news_article.id 목록',
  source_urls   JSON         DEFAULT NULL COMMENT '근거 출처 URL 목록',
  as_of         DATETIME     DEFAULT NULL COMMENT '답의 기준 시각(KST)',
  answered_by   VARCHAR(100) DEFAULT NULL COMMENT '답 작성 주체(모델명 또는 ADMIN)',
  created_at    DATETIME     DEFAULT CURRENT_TIMESTAMP,
  updated_at    DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uq_headline_sort (headline_id, sort_no),
  CONSTRAINT fk_headline_question FOREIGN KEY (headline_id) REFERENCES news_headline (id) ON DELETE CASCADE,
  CONSTRAINT news_headline_question_chk_1 CHECK (answer_status IN ('PENDING', 'ANSWERED', 'PARTIAL'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='헤드라인별 예상 질문과 답';
