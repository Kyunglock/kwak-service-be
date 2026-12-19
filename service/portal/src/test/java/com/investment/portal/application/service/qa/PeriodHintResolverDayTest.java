package com.investment.portal.application.service.qa;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** 하루 표현(DAY_NEWS). "오늘"을 인자로 고정해 날짜 경계에 흔들리지 않게 한다. */
class PeriodHintResolverDayTest {

    /** 2026-12-18 금요일 */
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 18);

    private final PeriodHintResolver resolver = new PeriodHintResolver();

    private Optional<LocalDate> day(String hint) {
        return resolver.resolveDay(hint, TODAY);
    }

    @Test
    void 상대_날짜() {
        assertThat(day("오늘")).contains(TODAY);
        assertThat(day("어제")).contains(LocalDate.of(2026, 12, 17));
        assertThat(day("그제")).contains(LocalDate.of(2026, 12, 16));
        assertThat(day("그저께")).contains(LocalDate.of(2026, 12, 16));
        assertThat(day("엊그제")).contains(LocalDate.of(2026, 12, 16));
        assertThat(day("3일 전")).contains(LocalDate.of(2026, 12, 15));
    }

    @Test
    void 요일() {
        assertThat(day("지난 금요일")).contains(LocalDate.of(2026, 12, 11));
        assertThat(day("지난주 월요일")).contains(LocalDate.of(2026, 12, 7));
        assertThat(day("화요일")).contains(LocalDate.of(2026, 12, 15));
        assertThat(day("금요일")).contains(TODAY);
    }

    @Test
    void 절대_날짜() {
        assertThat(day("12월 15일")).contains(LocalDate.of(2026, 12, 15));
        assertThat(day("12/15")).contains(LocalDate.of(2026, 12, 15));
        assertThat(day("2026-11-20")).contains(LocalDate.of(2026, 11, 20));
        assertThat(day("2025년 3월 4일")).contains(LocalDate.of(2025, 3, 4));
    }

    @Test
    void 연도_없는_날짜가_미래면_작년으로_본다() {
        assertThat(day("12월 25일")).contains(LocalDate.of(2025, 12, 25));
    }

    @Test
    void 모르거나_없거나_미래인_날짜는_비운다() {
        assertThat(day(null)).isEmpty();
        assertThat(day(" ")).isEmpty();
        assertThat(day("요즘")).isEmpty();
        assertThat(day("이번 주")).isEmpty();
        assertThat(day("2월 30일")).isEmpty();
        assertThat(day("2027-01-05")).isEmpty();
    }
}
