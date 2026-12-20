package com.investment.portal.weather;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

@Component
class WeatherQuotes {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final Cache<String, Series> cache = Caffeine.newBuilder().maximumSize(1024)
            .expireAfterWrite(Duration.ofSeconds(45)).build();
    private final ObjectMapper mapper;

    WeatherQuotes(ObjectMapper mapper) { this.mapper = mapper; }

    enum Market {
        US("^IXIC", "America/New_York"), KOSPI("^KS11", "Asia/Seoul"), KOSDAQ("^KQ11", "Asia/Seoul");
        final String symbol;
        final ZoneId zone;

        Market(String symbol, String zone) {
            this.symbol = symbol;
            this.zone = ZoneId.of(zone);
        }

        static Market of(String ticker) {
            return ticker.endsWith(".KS") ? KOSPI : ticker.endsWith(".KQ") ? KOSDAQ : US;
        }
    }

    record Series(NavigableMap<LocalDate,BigDecimal> prices, Instant sessionEnd, Instant requestedAt) {
        boolean crossedClose(Instant now) {
            return requestedAt.isBefore(sessionEnd) && !now.isBefore(sessionEnd);
        }
        boolean closed(LocalDate day, ZoneId zone, Instant now) {
            LocalDate today = now.atZone(zone).toLocalDate();
            return day.isBefore(today) || (day.equals(today) && sessionEnd.atZone(zone).toLocalDate().equals(day)
                    && !now.isBefore(sessionEnd));
        }
    }

    record Snapshot(LocalDate baseDay, BigDecimal basePrice, BigDecimal baseIndex,
                    LocalDate day, BigDecimal price, BigDecimal indexValue, boolean due) {}

    Snapshot read(String ticker, LocalDate start, LocalDate target, Instant now, boolean early) {
        Market market = Market.of(ticker);
        LocalDate from = start.withDayOfMonth(1).minusDays(7);
        Series index = series(market.symbol, market, from, early);
        Series stock = series(ticker, market, from, early);
        return compare(stock, index, market, start, target, now, early);
    }

    static Snapshot compare(Series stock, Series index, Market market, LocalDate start,
                            LocalDate target, Instant now, boolean early) {
        // Use the index calendar. A suspended stock must not shift the settlement day.
        LocalDate base = index.prices.ceilingKey(start);
        if (base == null || !stock.closed(base, market.zone, now) || !index.closed(base, market.zone, now))
            throw new IllegalStateException("예측일 종가가 아직 확정되지 않았습니다.");
        LocalDate end = index.prices.ceilingKey(target);
        boolean due = end != null && stock.closed(end, market.zone, now) && index.closed(end, market.zone, now);
        LocalDate day = due ? end : index.prices.lastKey();
        if (early && !due && !day.equals(stock.prices.lastKey()))
            throw new IllegalStateException("종목과 지수의 시세 날짜가 다릅니다.");
        if (!stock.prices.containsKey(base) || !stock.prices.containsKey(day))
            throw new IllegalStateException("비교할 종목 시세가 없습니다.");
        return new Snapshot(base, stock.prices.get(base), index.prices.get(base),
                day, stock.prices.get(day), index.prices.get(day), due);
    }

    private Series series(String symbol, Market market, LocalDate from, boolean fresh) {
        if (fresh) return fetch(symbol, market, from);
        String key = symbol + ":" + from;
        Series result = cache.get(key, ignored -> fetch(symbol, market, from));
        if (result.crossedClose(Instant.now())) {
            cache.invalidate(key);
            return cache.get(key, ignored -> fetch(symbol, market, from));
        }
        return result;
    }

    private Series fetch(String symbol, Market market, LocalDate from) {
        Instant requestedAt = Instant.now();
        String encoded = URLEncoder.encode(symbol, StandardCharsets.UTF_8);
        URI uri = URI.create("https://query1.finance.yahoo.com/v8/finance/chart/" + encoded
                + "?interval=1d&period1=" + from.atStartOfDay(market.zone).toEpochSecond()
                + "&period2=" + Instant.now().getEpochSecond());
        var request = HttpRequest.newBuilder(uri).header("User-Agent","Mozilla/5.0")
                .timeout(Duration.ofSeconds(7)).build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IllegalStateException("시세 조회 실패");
            JsonNode data = mapper.readTree(response.body()).at("/chart/result/0");
            JsonNode times = data.path("timestamp");
            JsonNode closes = data.at("/indicators/quote/0/close");
            TreeMap<LocalDate,BigDecimal> prices = new TreeMap<>();
            for (int i = 0; i < times.size(); i++) {
                if (closes.path(i).asDouble() <= 0) continue;
                LocalDate date = Instant.ofEpochSecond(times.get(i).asLong()).atZone(market.zone).toLocalDate();
                prices.put(date, closes.get(i).decimalValue().setScale(4, RoundingMode.HALF_UP));
            }
            long close = data.at("/meta/currentTradingPeriod/regular/end").asLong();
            if (prices.isEmpty() || close <= 0) throw new IllegalStateException("시세가 없습니다.");
            ZonedDateTime end = Instant.ofEpochSecond(close).atZone(market.zone);
            if (market != Market.US && end.toLocalTime().isBefore(LocalTime.of(15,30)))
                end = end.with(LocalTime.of(15,30));
            return new Series(prices, end.toInstant(), requestedAt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
