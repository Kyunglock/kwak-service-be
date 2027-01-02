package com.investment.portal.application.service.calendar;

import com.investment.portal.application.service.calendar.MarketCalendarService.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

class MarketCalendarServiceTest {

    private TimeZone original;

    @BeforeEach
    void serverInUtc() {
        original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @AfterEach
    void restore() {
        TimeZone.setDefault(original);
    }

    private static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    @Test
    void 서버가_UTC여도_오늘은_KST_날짜다() {
        // UTC 2026-12-31 16:30 = KST 2027-01-01 01:30
        var service = CalendarFixture.service("2027-01-01T01:30");
        assertThat(service.today()).isEqualTo(d("2027-01-01"));
        assertThat(service.now()).isEqualTo(LocalDateTime.parse("2027-01-01T01:30"));
    }

    @Test
    void 미국_정규장은_서머타임에_따라_KST로_바뀐다() {
        // 2027 서머타임: 3/14 시작, 11/7 종료
        assertThat(MarketCalendarService.regularOpenKst("US", d("2027-03-12"))).isEqualTo(LocalDateTime.parse("2027-03-12T23:30"));
        assertThat(MarketCalendarService.regularCloseKst("US", d("2027-03-12"))).isEqualTo(LocalDateTime.parse("2027-03-13T06:00"));
        assertThat(MarketCalendarService.regularOpenKst("US", d("2027-03-14"))).isEqualTo(LocalDateTime.parse("2027-03-14T22:30"));
        assertThat(MarketCalendarService.regularOpenKst("US", d("2027-03-15"))).isEqualTo(LocalDateTime.parse("2027-03-15T22:30"));
        assertThat(MarketCalendarService.regularCloseKst("US", d("2027-03-15"))).isEqualTo(LocalDateTime.parse("2027-03-16T05:00"));
        assertThat(MarketCalendarService.regularOpenKst("US", d("2027-11-05"))).isEqualTo(LocalDateTime.parse("2027-11-05T22:30"));
        assertThat(MarketCalendarService.regularOpenKst("US", d("2027-11-07"))).isEqualTo(LocalDateTime.parse("2027-11-07T23:30"));
        assertThat(MarketCalendarService.regularCloseKst("US", d("2027-11-08"))).isEqualTo(LocalDateTime.parse("2027-11-09T06:00"));
    }

    @Test
    void 한국_정규장은_9시부터_15시30분() {
        assertThat(MarketCalendarService.regularOpenKst("KR", d("2027-01-05"))).isEqualTo(LocalDateTime.parse("2027-01-05T09:00"));
        assertThat(MarketCalendarService.regularCloseKst("KR", d("2027-01-05"))).isEqualTo(LocalDateTime.parse("2027-01-05T15:30"));
    }

    @Test
    void 주말_휴장일_단축거래일_정규일을_판정한다() {
        var service = CalendarFixture.service("2027-01-01T09:00");
        assertThat(service.session("KR", d("2027-01-02")).status()).isEqualTo(Status.WEEKEND);
        var newYear = service.session("KR", d("2027-01-01"));
        assertThat(newYear.status()).isEqualTo(Status.CLOSED);
        assertThat(newYear.holiday().holidayName()).isEqualTo("신정");
        var late = service.session("KR", d("2027-01-04"));
        assertThat(late.status()).isEqualTo(Status.LATE_OPEN);
        assertThat(late.openKst()).isEqualTo(LocalDateTime.parse("2027-01-04T10:00"));
        var early = service.session("US", d("2027-11-26"));
        assertThat(early.status()).isEqualTo(Status.EARLY_CLOSE);
        assertThat(early.closeKst()).isEqualTo(LocalDateTime.parse("2027-11-27T03:00"));
        var normal = service.session("US", d("2027-01-05"));
        assertThat(normal.status()).isEqualTo(Status.OPEN);
        assertThat(normal.openKst()).isEqualTo(LocalDateTime.parse("2027-01-05T23:30"));
    }

    @Test
    void 다음_거래일은_휴장과_주말을_건너뛴다() {
        var service = CalendarFixture.service("2027-01-01T09:00");
        assertThat(service.nextTradingSession("KR", d("2027-01-01")).orElseThrow().date()).isEqualTo(d("2027-01-04"));
        assertThat(service.nextTradingSession("KR", d("2027-02-05")).orElseThrow().date()).isEqualTo(d("2027-02-10"));
        assertThat(service.nextTradingSession("US", d("2027-01-15")).orElseThrow().date()).isEqualTo(d("2027-01-19"));
    }

    @Test
    void 단축거래일의_KST_시각이_비어_있으면_현지_시각으로_계산한다() {
        var h = new com.investment.portal.domain.entity.calendar.MarketHoliday("US", d("2027-11-26"),
                "Day after Thanksgiving", "EARLY_CLOSE", java.time.LocalTime.of(9, 30), java.time.LocalTime.of(13, 0),
                null, null, null);
        var s = MarketCalendarService.sessionOf(h);
        assertThat(s.openKst()).isEqualTo(LocalDateTime.parse("2027-11-26T23:30"));
        assertThat(s.closeKst()).isEqualTo(LocalDateTime.parse("2027-11-27T03:00"));
    }

    @Test
    void 종목_코드로_시장을_정한다() {
        assertThat(MarketCalendarService.marketOf("005930.KS")).isEqualTo("KR");
        assertThat(MarketCalendarService.marketOf("263750.KQ")).isEqualTo("KR");
        assertThat(MarketCalendarService.marketOf("005930")).isEqualTo("KR");
        assertThat(MarketCalendarService.marketOf("AAPL")).isEqualTo("US");
    }

    @Test
    void 미국_휴일_이름을_한국어로_보여준다() {
        assertThat(MarketCalendarService.holidayLabel(CalendarFixture.HOLIDAYS.get(1))).isEqualTo("신정");
        assertThat(MarketCalendarService.holidayLabel(CalendarFixture.HOLIDAYS.get(10))).isEqualTo("추수감사절 다음 날");
        assertThat(MarketCalendarService.holidayLabel(CalendarFixture.HOLIDAYS.get(11))).isEqualTo("크리스마스 대체 휴일");
        assertThat(MarketCalendarService.holidayLabel(CalendarFixture.HOLIDAYS.get(0))).isEqualTo("신정");
    }
}
