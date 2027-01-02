package com.investment.portal.api.controller.portfolio;

import com.investment.portal.application.service.calendar.MarketCalendarService;
import com.investment.portal.domain.entity.calendar.MarketHoliday;
import kwak.common.util.ResponseUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 포트폴리오 브리핑의 "다가오는 일정". 오늘(KST)부터 7일 동안의 휴장·단축 거래일과 중요도 3 발표 일정을
 * 보유 종목의 시장(KR/US)에 맞는 것만 돌려준다. 시각은 전부 KST 다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/portfolios")
public class PortfolioCalendarController {

    static final int DAYS = 7;
    static final int MIN_IMPORTANCE = 3;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final MarketCalendarService calendar;

    /**
     * @param kind   HOLIDAY(휴장) / EARLY_CLOSE(조기 폐장) / LATE_OPEN(지연 개장) / EVENT(발표 일정)
     * @param time   EVENT 는 발표 시각, 단축 거래일은 "개장~폐장" (KST). 없으면 null
     * @param market KR / US
     */
    public record Item(String date, String time, String market, String kind, String title, Integer importance) {}

    public record Calendar(String start, String end, List<String> markets, List<Item> items) {}

    @GetMapping("/{portfolioId}/briefing-calendar")
    public ResponseEntity<?> upcoming(@AuthenticationPrincipal String userId, @PathVariable Long portfolioId) {
        if (userId == null) return ResponseEntity.badRequest().build();
        LocalDate start = calendar.today();
        LocalDate end = start.plusDays(DAYS - 1);
        List<String> markets = calendar.holdingMarkets(userId, portfolioId).stream()
                .filter(MarketCalendarService.MARKETS::contains).sorted().toList();
        List<Item> items = new ArrayList<>();
        if (!markets.isEmpty()) {
            for (MarketHoliday h : calendar.holidays(markets, start, end)) {
                items.add(holidayItem(h));
            }
            calendar.events(markets, null, start, end, MIN_IMPORTANCE, 50).forEach(e -> items.add(new Item(
                    e.eventDt().toString(), e.eventTime() == null ? null : e.eventTime().format(TIME),
                    e.market(), "EVENT", e.title(), e.importance())));
            items.sort(Comparator.comparing(Item::date)
                    .thenComparing(i -> "EVENT".equals(i.kind()))
                    .thenComparing(i -> i.time() == null ? "99" : i.time()));
        }
        return ResponseUtil.success(new Calendar(start.toString(), end.toString(), markets, items));
    }

    private static Item holidayItem(MarketHoliday h) {
        String title = MarketCalendarService.holidayLabel(h);
        if (h.closed()) {
            return new Item(h.holidayDt().toString(), null, h.market(), "HOLIDAY", title, null);
        }
        var s = MarketCalendarService.sessionOf(h);
        return new Item(h.holidayDt().toString(), s.openKst().format(TIME) + "~" + s.closeKst().format(TIME),
                h.market(), h.sessionType(), title, null);
    }
}
