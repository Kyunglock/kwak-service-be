package com.investment.portal.weather;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.investment.portal.domain.repository.stock.StockResolveMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.investment.portal.weather.WeatherService.*;
import static com.investment.portal.weather.WeatherQuotes.*;

class WeatherTest {
    private final LocalDate day = LocalDate.of(2026, 12, 18);
    private final BigDecimal hundred = BigDecimal.valueOf(100);

    private Entry row(int id, String direction, int price, int index) {
        return new Entry(id,"m:u",null,"demo","AAPL" + id,direction,day.minusMonths(1),day,"",
                day.minusMonths(1).atStartOfDay(),day.minusMonths(1),hundred,hundred,day,
                BigDecimal.valueOf(price),BigDecimal.valueOf(index),day.atTime(10,id),null);
    }

    @Test void tiesWinBothWaysAndLossCanBeatIndex() {
        for (String side : List.of("UP","DOWN")) {
            var board = WeatherBoard.build(List.of(row(1,side,90,90)),"u",false,day,false);
            assertThat(board.scores().getFirst().reverseHits()).isOne();
            assertThat(board.forecasts().getFirst().hit()).isTrue();
            assertThat(board.best()).isNull();
        }
        assertThat(WeatherBoard.forecast(row(2,"UP",97,95),1,"u",false).hit()).isTrue();
        assertThat(WeatherBoard.forecast(row(3,"DOWN",103,105),1,"u",false).hit()).isTrue();
    }

    @Test void settledForecastRetainsOwnershipWithoutGrantingStopPermission() {
        var settled = row(1, "UP", 104, 100);
        var owner = WeatherBoard.forecast(settled, 1, "u", false);
        assertThat(owner.mine()).isTrue();
        assertThat(owner.canStop()).isFalse();
        assertThat(WeatherBoard.forecast(settled, 1, "other", true).mine()).isFalse();
    }

    @Test void weeklyAndMonthlyRankingAndStreaks() {
        var rows = IntStream.rangeClosed(1,5).mapToObj(i -> row(i,"UP",i <= 3 ? 110 : 90,100)).toList();
        var board = WeatherBoard.build(rows,"u",false,day.plusDays(1),true);
        assertThat(board.best().hits()).isEqualTo(3);
        assertThat(board.scores().getFirst().streak()).isEqualTo(-2);
        assertThat(board.best().longestWin()).isEqualTo(3);
        assertThat(WeatherBoard.build(rows,"u",false,day.plusDays(1),false).scores()).isEmpty();
    }

    @Test void weekendRollsForwardAndNoPrematureSettlement() {
        var monday = day.plusDays(3);
        var end = monday.atTime(16,0).atZone(Market.US.zone).toInstant();
        var prices = new Series(new TreeMap<>(Map.of(day,hundred,monday,BigDecimal.TEN)),end,end.minusSeconds(10));
        assertThat(prices.crossedClose(end.minusSeconds(1))).isFalse();
        assertThat(prices.crossedClose(end)).isTrue();
        assertThat(compare(prices,prices,Market.US,day,day.plusDays(1),end.minusSeconds(10),false).due()).isFalse();
        assertThat(compare(prices,prices,Market.US,day,day.plusDays(1),end,false).day()).isEqualTo(monday);
        assertThat(compare(prices,prices,Market.US,day,day.plusDays(1),end,false).due()).isTrue();
    }

    @Test void noProxyOrBackdating() {
        var stocks = mock(StockResolveMapper.class);
        when(stocks.findCanonicalTicker("AAPL")).thenReturn(Optional.of("AAPL"));
        var service = new WeatherService(mock(JdbcTemplate.class),stocks,mock(WeatherQuotes.class));
        assertThatThrownBy(() -> service.register("u",false,new Draft("AAPL","UP",null,"guest","",null)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.register("u",false,new Draft("AAPL","UP",null,null,"",LocalDate.of(2000,1,1))))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.delete(1,false)).isInstanceOf(ResponseStatusException.class);
    }

    @Test @EnabledIfEnvironmentVariable(named="WEATHER_MYSQL_TEST",matches="true")
    void localMysqlLifecycle() {
        var db = new JdbcTemplate(new DriverManagerDataSource("jdbc:mysql://127.0.0.1:33579/weather_test","root",""));
        var stocks = mock(StockResolveMapper.class);
        when(stocks.findCanonicalTicker("AAPL")).thenReturn(Optional.of("AAPL"));
        var quotes = mock(WeatherQuotes.class);
        var service = new WeatherService(db,stocks,quotes);
        String user = UUID.randomUUID().toString();
        var draft = new Draft("AAPL","UP",null,null,"",null);
        try {
            service.register(user,false,draft);
            var e = service.entries().getFirst();
            assertThat(e.targetDay()).isEqualTo(e.startDay().plusMonths(1));
            assertThatThrownBy(() -> service.register(user,false,draft)).isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> service.stop(e.id(),user,false," ")).isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> service.stop(e.id(),"other",false,"exit")).isInstanceOf(ResponseStatusException.class);
            when(quotes.read(anyString(),any(),any(),any(),eq(true)))
                    .thenReturn(new Snapshot(day,hundred,hundred,day,hundred,hundred,false));
            service.stop(e.id(),user,false,"exit");
            assertThat(service.entries().getFirst().reason()).isEqualTo("exit");
            assertThatThrownBy(() -> service.stop(e.id(),user,false,"again")).isInstanceOf(ResponseStatusException.class);
            service.register(user,false,draft);
            long next = service.entries().getFirst().id();
            when(quotes.read(anyString(),any(),any(),any(),eq(false)))
                    .thenReturn(new Snapshot(day,hundred,hundred,day,BigDecimal.valueOf(99),hundred,true));
            service.refreshOpen();
            service.refreshOpen();
            var board = WeatherBoard.build(service.entries(), user, false, day.plusDays(1), false);
            assertThat(board.forecasts().getFirst().hit()).isFalse();
            assertThat(board.forecasts().getFirst().canStop()).isFalse();
            assertThat(board.forecasts().getLast().reason()).isEqualTo("exit");
            verify(quotes,times(1)).read(anyString(),any(),any(),any(),eq(false));
            service.delete(next,true);
        } finally {
            db.update("DELETE FROM tbl_stock_weather WHERE player_key=?", "m:" + user);
        }
    }

    @Test @EnabledIfEnvironmentVariable(named="WEATHER_QUOTES_TEST",matches="true")
    void liveQuotes() {
        var feed = new WeatherQuotes(new ObjectMapper());
        for (String ticker : List.of("AAPL","005930.KS","247540.KQ")) {
            var today = LocalDate.now();
            assertThat(feed.read(ticker,today.minusDays(18),today.minusDays(7),Instant.now(),false).due()).isTrue();
        }
    }
}
