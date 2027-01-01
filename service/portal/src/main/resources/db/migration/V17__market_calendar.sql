-- 증시 휴장일과 주요 발표 일정 (#69)
-- 두 테이블은 2027-01-01 운영 DB(invdb)에 먼저 만들었다. 이 파일은 스키마 기록용이라 IF NOT EXISTS 로 둔다.
-- 데이터는 코드가 채우지 않는다 — 매년 연말에 다음 해분을 직접 넣는다.
-- 시간 기준은 KST 다. market_event.event_dt/event_time 은 KST, 발표 현지 날짜·시각은 src_* 에 남긴다.
-- market_holiday.holiday_dt 는 거래소 기준 세션 날짜, 단축 거래일의 실제 시각은 open_at_kst/close_at_kst 로 본다.

CREATE TABLE IF NOT EXISTS market_holiday (
  market       VARCHAR(2)   NOT NULL COMMENT 'KR=한국거래소(유가·코스닥), US=NYSE/NASDAQ',
  holiday_dt   DATE         NOT NULL COMMENT '거래소 기준 세션 날짜(US 세션은 KST로 당일 밤~다음날 새벽)',
  holiday_name VARCHAR(100) NOT NULL,
  session_type VARCHAR(12)  NOT NULL DEFAULT 'CLOSED' COMMENT 'CLOSED=휴장, EARLY_CLOSE=조기폐장, LATE_OPEN=지연개장',
  open_time    TIME         DEFAULT NULL COMMENT '현지 시각',
  close_time   TIME         DEFAULT NULL COMMENT '현지 시각',
  note         VARCHAR(255) DEFAULT NULL,
  source_url   VARCHAR(500) DEFAULT NULL,
  created_at   DATETIME     DEFAULT CURRENT_TIMESTAMP,
  updated_at   DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  open_at_kst  DATETIME     DEFAULT NULL COMMENT '개장 시각(KST)',
  close_at_kst DATETIME     DEFAULT NULL COMMENT '폐장 시각(KST)',
  PRIMARY KEY (market, holiday_dt),
  CONSTRAINT market_holiday_chk_1 CHECK (market IN ('KR', 'US')),
  CONSTRAINT market_holiday_chk_2 CHECK (session_type IN ('CLOSED', 'EARLY_CLOSE', 'LATE_OPEN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='증시 휴장일·단축 거래일 (주말 제외, 평일만)';

CREATE TABLE IF NOT EXISTS market_event (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  market      VARCHAR(2)   NOT NULL COMMENT 'KR/US',
  event_dt    DATE         NOT NULL COMMENT 'KST 날짜',
  event_time  TIME         DEFAULT NULL COMMENT 'KST 시각',
  event_type  VARCHAR(20)  NOT NULL COMMENT 'FOMC,CPI,NFP,PPI,JOLTS,GDP,PCE,BOK_RATE,KR_EXPIRY,US_EXPIRY 등',
  title       VARCHAR(200) NOT NULL,
  ref_period  VARCHAR(10)  DEFAULT NULL COMMENT '대상 기간(2027-01, 2027Q1)',
  importance  TINYINT      NOT NULL DEFAULT 2 COMMENT '1~3',
  note        VARCHAR(255) DEFAULT NULL,
  source_url  VARCHAR(500) DEFAULT NULL,
  created_at  DATETIME     DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  src_tz      VARCHAR(32)  DEFAULT NULL COMMENT '원래 발표 기준 시간대',
  src_dt      DATE         DEFAULT NULL COMMENT '현지 날짜',
  src_time    TIME         DEFAULT NULL COMMENT '현지 시각',
  PRIMARY KEY (id),
  UNIQUE KEY uk_event (market, event_type, event_dt, title),
  KEY ix_dt (event_dt)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='주요 경제지표·정책 발표 일정 (event_dt/event_time은 KST, 원래 현지 시각은 src_*)';
