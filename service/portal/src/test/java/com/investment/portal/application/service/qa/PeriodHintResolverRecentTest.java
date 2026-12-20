package com.investment.portal.application.service.qa;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** 최근 소식(STOCK_NEWS)의 기간 표현. "오늘"을 인자로 고정한다. */
class PeriodHintResolverRecentTest {

    /** 2026-12-18 금요일 */
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 18);

    private final PeriodHintResolver resolver = new PeriodHintResolver();

    private PeriodHintResolver.DateRange recent(String hint) {
        return resolver.resolveRecent(hint, TODAY);
    }

    private static PeriodHintResolver.DateRange range(String start, String end) {
        return new PeriodHintResolver.DateRange(LocalDate.parse(start), LocalDate.parse(end));
    }

    @Test
    void 기간이_없거나_요즘이면_최근_7일() {
        assertThat(recent(null)).isEqualTo(range("2026-12-12", "2026-12-18"));
        assertThat(recent("")).isEqualTo(range("2026-12-12", "2026-12-18"));
        assertThat(recent("요즘")).isEqualTo(range("2026-12-12", "2026-12-18"));
        assertThat(recent("최근")).isEqualTo(range("2026-12-12", "2026-12-18"));
        assertThat(recent("알 수 없는 표현")).isEqualTo(range("2026-12-12", "2026-12-18"));
    }

    @Test
    void 이번_주와_지난주() {
        assertThat(recent("이번 주")).isEqualTo(range("2026-12-14", "2026-12-18"));
        assertThat(recent("이번주")).isEqualTo(range("2026-12-14", "2026-12-18"));
        assertThat(recent("지난주")).isEqualTo(range("2026-12-07", "2026-12-13"));
    }

    @Test
    void 지난주_요일은_그날_하루() {
        assertThat(recent("지난주 월요일")).isEqualTo(range("2026-12-07", "2026-12-07"));
    }

    @Test
    void 이번_달과_지난달() {
        assertThat(recent("이번 달")).isEqualTo(range("2026-12-01", "2026-12-18"));
        assertThat(recent("지난달")).isEqualTo(range("2026-11-01", "2026-11-30"));
    }

    @Test
    void 최근_N일_N개월() {
        assertThat(recent("최근 3일")).isEqualTo(range("2026-12-15", "2026-12-18"));
        assertThat(recent("최근 2개월")).isEqualTo(range("2026-10-18", "2026-12-18"));
    }

    @Test
    void 하루로_풀리는_표현은_그날_하루() {
        assertThat(recent("어제")).isEqualTo(range("2026-12-17", "2026-12-17"));
        assertThat(recent("12월 15일")).isEqualTo(range("2026-12-15", "2026-12-15"));
    }

    @Test
    void 최근_류_표현인지_가린다() {
        assertThat(resolver.isRecentHint("요즘")).isTrue();
        assertThat(resolver.isRecentHint("이번 주")).isTrue();
        assertThat(resolver.isRecentHint("지난달")).isTrue();
        assertThat(resolver.isRecentHint("지난주 월요일")).isFalse();
        assertThat(resolver.isRecentHint("어제")).isFalse();
        assertThat(resolver.isRecentHint("그날")).isFalse();
        assertThat(resolver.isRecentHint(null)).isFalse();
    }
}
