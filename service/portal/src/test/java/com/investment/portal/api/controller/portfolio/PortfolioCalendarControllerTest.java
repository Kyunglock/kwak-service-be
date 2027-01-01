package com.investment.portal.api.controller.portfolio;

import com.investment.portal.api.controller.portfolio.PortfolioCalendarController.Calendar;
import com.investment.portal.api.controller.portfolio.PortfolioCalendarController.Item;
import com.investment.portal.application.service.calendar.CalendarFixture;
import com.investment.portal.application.service.calendar.MarketCalendarService;
import com.investment.portal.domain.repository.calendar.MarketCalendarMapper;
import kwak.common.application.dto.RokResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PortfolioCalendarControllerTest {

    private Calendar call(MarketCalendarMapper mapper, String kstNow) {
        var api = new PortfolioCalendarController(new MarketCalendarService(mapper, CalendarFixture.kst(kstNow)));
        return (Calendar) ((RokResponse<?>) api.upcoming("alice", 1L).getBody()).getData();
    }

    @Test
    void 보유_종목_시장의_7일간_휴장일과_중요도3_일정만_보여준다() {
        MarketCalendarMapper mapper = CalendarFixture.mapper();
        when(mapper.findHoldingMarkets("alice", 1L)).thenReturn(List.of("US"));

        Calendar body = call(mapper, "2027-01-01T09:00");

        assertEquals("2027-01-01", body.start());
        assertEquals("2027-01-07", body.end());
        assertEquals(List.of("US"), body.markets());
        // JOLTS(중요도 2)와 한국 일정은 빠진다. 1/8 고용보고서는 7일 밖이다
        assertEquals(List.of(new Item("2027-01-01", null, "US", "HOLIDAY", "신정", null)), body.items());
    }

    @Test
    void 단축_거래일은_KST_거래_시간을_함께_준다() {
        MarketCalendarMapper mapper = CalendarFixture.mapper();
        when(mapper.findHoldingMarkets("alice", 1L)).thenReturn(List.of("KR", "US"));

        Calendar body = call(mapper, "2027-01-03T09:00");

        assertEquals(List.of(
                new Item("2027-01-04", "10:00~15:30", "KR", "LATE_OPEN", "새해 첫 거래일", null),
                new Item("2027-01-08", "22:30", "US", "EVENT", "미국 고용보고서(비농업고용·실업률)", 3)), body.items());
    }

    @Test
    void 보유_종목이_없으면_빈_목록() {
        MarketCalendarMapper mapper = CalendarFixture.mapper();
        when(mapper.findHoldingMarkets("alice", 1L)).thenReturn(List.of());
        assertEquals(List.of(), call(mapper, "2027-01-01T09:00").items());
    }

    @Test
    void 비로그인은_조회하지_않는다() {
        MarketCalendarMapper mapper = CalendarFixture.mapper();
        var api = new PortfolioCalendarController(new MarketCalendarService(mapper));
        assertEquals(400, api.upcoming(null, 1L).getStatusCode().value());
    }
}
