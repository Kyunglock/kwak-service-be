package com.investment.portal.application.service.portfolio;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.investment.portal.application.dto.portfolio.item.PortfolioPositionDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

@Component
@Slf4j
class DomesticClosingPrices {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final AsyncCache<String, Optional<Close>> cache = Caffeine.newBuilder()
            .maximumSize(5000).expireAfterWrite(Duration.ofMinutes(5)).buildAsync();
    private final Semaphore slots = new Semaphore(8);

    record Close(LocalDate date, BigDecimal price, LocalDate priorDate, BigDecimal priorClose) {}

    List<PortfolioPositionDto> complete(List<PortfolioPositionDto> rows) {
        var now = LocalDateTime.now(SEOUL);
        var cutoff = now.toLocalTime().isBefore(LocalTime.of(15, 40))
                ? now.toLocalDate().minusDays(1) : now.toLocalDate();
        Map<String, CompletableFuture<Optional<Close>>> requests = new HashMap<>();
        for (var row : rows) {
            String ticker = row.getStockCd();
            if (ticker == null || !ticker.matches("[0-9]{6}|[A-Z0-9]{6}[.]K[SQX]")) continue;
            if (valid(row, cutoff) && cutoff.equals(row.getPriceDt())) continue;
            String code = ticker.substring(0, 6);
            requests.put(ticker, cache.get(code + cutoff, key -> fetch(code, cutoff)));
        }
        if (requests.isEmpty()) return rows;
        try {
            CompletableFuture.allOf(requests.values().toArray(CompletableFuture[]::new)).get(2200, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            log.warn("국내 종가 일부 조회 실패: {}", e.toString());
        }
        return rows.stream().map(row -> {
            var future = requests.get(row.getStockCd());
            if (future == null) return row;
            var close = future.exceptionally(e -> Optional.empty()).getNow(Optional.empty());
            if (valid(row, cutoff) && (close.isEmpty() || close.get().date().isBefore(row.getPriceDt()))) return row;
            return row.toBuilder().priceDt(close.map(Close::date).orElse(null))
                    .closePrice(close.map(Close::price).orElse(null))
                    .priorDate(close.map(Close::priorDate).orElse(null))
                    .priorClose(close.map(Close::priorClose).orElse(null)).build();
        }).toList();
    }

    private boolean valid(PortfolioPositionDto row, LocalDate cutoff) {
        return row.getPriceDt() != null && !row.getPriceDt().isAfter(cutoff)
                && row.getClosePrice() != null && row.getClosePrice().signum() > 0;
    }

    Optional<Close> fetch(String code, LocalDate cutoff) {
        boolean acquired = false;
        try {
            slots.acquire();
            acquired = true;
            var request = HttpRequest.newBuilder(URI.create("https://m.stock.naver.com/api/stock/"
                    + code + "/price?pageSize=10&page=1")).timeout(Duration.ofSeconds(2)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) return parse(response.body(), cutoff);
            log.warn("국내 종가 조회 HTTP {}", response.statusCode());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("국내 종가 조회 실패: {}", e.toString());
        } finally {
            if (acquired) slots.release();
        }
        return Optional.empty();
    }

    static Optional<Close> parse(String body, LocalDate cutoff) throws java.io.IOException {
        var sessions = new TreeMap<LocalDate, BigDecimal>();
        for (var row : JSON.readTree(body)) {
            try {
                var date = LocalDate.parse(row.path("localTradedAt").asText());
                var price = new BigDecimal(row.path("closePrice").asText().replace(",", ""));
                if (!date.isAfter(cutoff) && price.signum() > 0)
                    sessions.put(date, price);
            } catch (DateTimeException | NumberFormatException ignored) {
                // Skip incomplete sessions.
            }
        }
        if (sessions.isEmpty()) return Optional.empty();
        var latest = sessions.pollLastEntry();
        var prior = sessions.lastEntry();
        return Optional.of(new Close(latest.getKey(), latest.getValue(),
                prior == null ? null : prior.getKey(), prior == null ? null : prior.getValue()));
    }
}
