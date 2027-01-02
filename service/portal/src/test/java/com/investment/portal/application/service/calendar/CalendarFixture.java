package com.investment.portal.application.service.calendar;

import com.investment.portal.domain.entity.calendar.MarketEvent;
import com.investment.portal.domain.entity.calendar.MarketHoliday;
import com.investment.portal.domain.repository.calendar.MarketCalendarMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 운영 DB 2027년 데이터 일부를 그대로 옮긴 가짜 매퍼. 조건 거르기는 SQL 과 같게 한다. */
public final class CalendarFixture {

    private CalendarFixture() {}

    public static final List<MarketHoliday> HOLIDAYS = List.of(
            closed("KR", "2027-01-01", "신정"),
            closed("US", "2027-01-01", "New Year's Day"),
            new MarketHoliday("KR", LocalDate.parse("2027-01-04"), "새해 첫 거래일", "LATE_OPEN",
                    LocalTime.of(10, 0), LocalTime.of(15, 30), "개장 1시간 지연",
                    LocalDateTime.parse("2027-01-04T10:00"), LocalDateTime.parse("2027-01-04T15:30")),
            closed("US", "2027-01-18", "Martin Luther King, Jr. Day"),
            closed("KR", "2027-02-08", "설날 연휴"),
            closed("KR", "2027-02-09", "설날 대체공휴일"),
            closed("KR", "2027-09-14", "추석 연휴"),
            closed("KR", "2027-09-15", "추석"),
            closed("KR", "2027-09-16", "추석 연휴"),
            closed("US", "2027-11-25", "Thanksgiving Day"),
            new MarketHoliday("US", LocalDate.parse("2027-11-26"), "Day after Thanksgiving", "EARLY_CLOSE",
                    LocalTime.of(9, 30), LocalTime.of(13, 0), null,
                    LocalDateTime.parse("2027-11-26T23:30"), LocalDateTime.parse("2027-11-27T03:00")),
            closed("US", "2027-12-24", "Christmas Day (observed)"));

    public static final List<MarketEvent> EVENTS = List.of(
            event(37, "US", "2027-01-06", "00:00", "JOLTS", "미국 구인·이직보고서(JOLTS)", "2026-11", 2),
            event(13, "US", "2027-01-08", "22:30", "NFP", "미국 고용보고서(비농업고용·실업률)", "2026-12", 3),
            event(1, "US", "2027-01-13", "22:30", "CPI", "미국 소비자물가지수(CPI)", "2026-12", 3),
            event(117, "KR", "2027-01-13", "08:00", "KR_EMP", "한국 고용동향 (12월 및 연간)", "2026-12", 2),
            event(81, "KR", "2027-01-14", null, "BOK_RATE", "한국은행 금통위 기준금리 결정", null, 3),
            event(89, "KR", "2027-01-14", "15:20", "KR_EXPIRY", "코스피200 선물·옵션 동시만기", "2027-01", 1),
            event(25, "US", "2027-01-28", "04:00", "FOMC", "FOMC 금리 결정", null, 3),
            event(2, "US", "2027-02-10", "22:30", "CPI", "미국 소비자물가지수(CPI)", "2027-01", 3));

    static MarketHoliday closed(String market, String date, String name) {
        return new MarketHoliday(market, LocalDate.parse(date), name, "CLOSED", null, null, null, null, null);
    }

    static MarketEvent event(long id, String market, String date, String time, String type, String title,
                             String ref, int importance) {
        return new MarketEvent(id, market, LocalDate.parse(date), time == null ? null : LocalTime.parse(time),
                type, title, ref, importance, null);
    }

    @SuppressWarnings("unchecked")
    public static MarketCalendarMapper mapper() {
        MarketCalendarMapper mapper = mock(MarketCalendarMapper.class);
        when(mapper.findHolidays(any(), any(), any())).thenAnswer(inv -> {
            Collection<String> markets = inv.getArgument(0);
            LocalDate start = inv.getArgument(1);
            LocalDate end = inv.getArgument(2);
            return HOLIDAYS.stream()
                    .filter(h -> markets == null || markets.isEmpty() || markets.contains(h.market()))
                    .filter(h -> !h.holidayDt().isBefore(start) && !h.holidayDt().isAfter(end))
                    .sorted(Comparator.comparing(MarketHoliday::holidayDt).thenComparing(MarketHoliday::market))
                    .toList();
        });
        when(mapper.findEvents(any(), any(), any(), any(), anyInt(), anyInt())).thenAnswer(inv -> {
            Collection<String> markets = inv.getArgument(0);
            Collection<String> types = inv.getArgument(1);
            LocalDate start = inv.getArgument(2);
            LocalDate end = inv.getArgument(3);
            int minImportance = inv.getArgument(4);
            int limit = inv.getArgument(5);
            return EVENTS.stream()
                    .filter(e -> markets == null || markets.isEmpty() || markets.contains(e.market()))
                    .filter(e -> types == null || types.isEmpty() || types.contains(e.eventType()))
                    .filter(e -> !e.eventDt().isBefore(start) && !e.eventDt().isAfter(end))
                    .filter(e -> e.importance() >= minImportance)
                    .sorted(Comparator.comparing(MarketEvent::eventDt)
                            .thenComparing(e -> e.eventTime() == null ? LocalTime.MAX : e.eventTime()))
                    .limit(limit).toList();
        });
        return mapper;
    }

    /** 서버 시간대와 무관하게 정한 순간. 문자열은 KST 시각이다. */
    public static Clock kst(String localDateTime) {
        Instant instant = LocalDateTime.parse(localDateTime).atZone(MarketCalendarService.KST).toInstant();
        return Clock.fixed(instant, ZoneOffset.UTC);
    }

    public static MarketCalendarService service(String kstNow) {
        return new MarketCalendarService(mapper(), kst(kstNow));
    }
}
