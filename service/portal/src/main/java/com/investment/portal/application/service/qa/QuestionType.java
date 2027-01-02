package com.investment.portal.application.service.qa;

/**
 * 시황 질의응답이 지원하는 고정 질문 유형. 자유 자연어를 목표로 하지 않는다 —
 * LLM이 이 중 하나를 못 고르면 항상 {@link #UNKNOWN}이다({@link QuestionIntentParser}).
 */
public enum QuestionType {
    /** "올해 애플 가장 많이 하락했던 날" */
    MAX_DROP_DAY,
    /** "삼성전자 최근 3개월 중 제일 오른 날" */
    MAX_GAIN_DAY,
    /** "테슬라 올해 수익률" */
    PERIOD_RETURN,
    /** "엔비디아 올해 최고가/최저가" */
    PERIOD_HIGH_LOW,
    /** "코카콜라 최근 배당 얼마씩" */
    DIVIDEND_SUMMARY,
    /** "애플 어제 무슨 일 있었어?" — 하루로 정해지는 날짜의 소식(기사·공시·그날 등락) */
    DAY_NEWS,
    /** "엔비디아 요즘 무슨 일 있어?", "애플 이번 주 뉴스" — 기간(기본 최근 7일)의 소식을 collector 검색으로 찾는다 */
    STOCK_NEWS,
    /** "오늘 한국장 열려?", "다음 FOMC 언제야?", "이번 주 주요 일정" — 증시 개장·휴장과 발표 일정. 종목이 필요 없다 */
    MARKET_CALENDAR,
    /** 위 유형 중 어느 것도 아님 — LLM이 화이트리스트 밖 값을 내놓거나 판단 불가일 때 */
    UNKNOWN;

    /** 대소문자·오타에 방어적으로 매핑. 못 찾으면 UNKNOWN — 예외를 던지지 않는다. */
    public static QuestionType fromRaw(String raw) {
        if (raw == null || raw.isBlank()) {
            return UNKNOWN;
        }
        try {
            return QuestionType.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return UNKNOWN;
        }
    }
}
