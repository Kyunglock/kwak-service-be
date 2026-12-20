package com.investment.portal.weather;

import com.investment.portal.domain.repository.stock.StockResolveMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static com.investment.portal.weather.WeatherQuotes.Market;
import static org.springframework.http.HttpStatus.*;

@Slf4j
@Service
@RequiredArgsConstructor
class WeatherService {
    private final JdbcTemplate db;
    private final StockResolveMapper stocks;
    private final WeatherQuotes quotes;
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    record Entry(long id, String playerKey, String guest, String nickname, String ticker,
                 String direction, LocalDate startDay, LocalDate targetDay, String evidence,
                 LocalDateTime createdAt, LocalDate baseDay, BigDecimal basePrice, BigDecimal baseIndex,
                 LocalDate quoteDay, BigDecimal price, BigDecimal indexValue, LocalDateTime finishedAt, String reason) {}
    record Draft(String ticker, String direction, LocalDate targetDay, String guest, String evidence,
                 LocalDate startDay) {}

    private static final String SELECT = """
            SELECT w.*, u.nickname FROM tbl_stock_weather w
            LEFT JOIN tbl_user u ON w.player_key=CONCAT('m:',u.user_id)
            """;
    private static final DataClassRowMapper<Entry> ROW = new DataClassRowMapper<>(Entry.class);

    List<Entry> entries() {
        return db.query(SELECT + " ORDER BY w.id DESC", ROW);
    }

    private static void require(boolean valid, HttpStatus status, String message) {
        if (!valid) throw new ResponseStatusException(status, message);
    }

    private static String clean(String s) { return s == null ? "" : s.strip(); }

    void register(String user, boolean admin, Draft draft) {
        String guest = clean(draft.guest()).replaceAll("(?U)\\s+", " ").strip();
        String evidence = clean(draft.evidence());
        require(guest.isEmpty() || admin, FORBIDDEN, "관리자만 대리 등록할 수 있습니다.");
        require(guest.length() <= 60 && evidence.length() <= 2000, BAD_REQUEST, "입력 길이를 확인하세요.");
        require("UP".equals(draft.direction()) || "DOWN".equals(draft.direction()), BAD_REQUEST, "방향을 선택하세요.");
        String input = clean(draft.ticker()).toUpperCase(Locale.ROOT);
        require(!input.isBlank() && input.length() <= 100, BAD_REQUEST, "종목을 입력하세요.");
        String ticker = stocks.findCanonicalTicker(input).orElseGet(() -> {
            var matches = stocks.findByExactName(input);
            require(matches.size() == 1, BAD_REQUEST, "종목을 확인할 수 없습니다. 티커 또는 종목 코드를 입력하세요.");
            return matches.getFirst().stockCd();
        });
        var market = Market.of(ticker);
        LocalDate start = LocalDate.now(market.zone);
        require(draft.startDay() == null || start.equals(draft.startDay()), BAD_REQUEST, "예측일은 해당 시장의 오늘만 가능합니다.");
        LocalDate target = draft.targetDay() == null ? start.plusMonths(1) : draft.targetDay();
        require(target.isAfter(start), BAD_REQUEST, "목표일은 예측일 이후여야 합니다.");
        String key = guest.isEmpty() ? "m:" + user : "g:" + guest.toLowerCase(Locale.ROOT);
        try {
            db.update("""
                    INSERT INTO tbl_stock_weather
                    (player_key,guest,ticker,direction,start_day,target_day,evidence,created_at)
                    VALUES (?,?,?,?,?,?,?,?)
                    """, key, guest.isEmpty() ? null : guest, ticker, draft.direction(),
                    start, target, evidence, LocalDateTime.now(SEOUL));
        } catch (DuplicateKeyException conflict) {
            throw new ResponseStatusException(CONFLICT, "이미 이 종목에 진행 중인 예측이 있습니다.");
        }
    }

    void stop(long id, String user, boolean admin, String reason) {
        var rows = db.query(SELECT + " WHERE w.id=?", ROW, id);
        require(!rows.isEmpty(), NOT_FOUND, "예측을 찾지 못했습니다.");
        Entry row = rows.getFirst();
        require(row.playerKey.equals("m:" + user) || (row.guest != null && admin), FORBIDDEN, "종료 권한이 없습니다.");
        require(row.finishedAt == null, CONFLICT, "이미 종료된 예측입니다.");
        String message = clean(reason);
        require(!message.matches("(?U)\\s*") && message.length() <= 500, BAD_REQUEST, "종료 사유를 1~500자로 입력하세요.");
        try {
            refresh(row, message);
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "기준 종가 또는 현재 시세를 확인할 수 없어 종료하지 않았습니다.");
        }
    }

    void delete(long id, boolean admin) {
        require(admin, FORBIDDEN, "관리자만 삭제할 수 있습니다.");
        db.update("DELETE FROM tbl_stock_weather WHERE id=?", id);
    }

    @Scheduled(initialDelay = 30000, fixedDelay = 60000)
    void refreshOpen() {
        for (Entry e : db.query(SELECT + " WHERE w.finished_at IS NULL ORDER BY w.target_day", ROW)) {
            try {
                refresh(e, null);
            } catch (IllegalStateException ex) {
                log.debug("Weather forecast {} pending: {}", e.id, ex.getMessage());
            } catch (RuntimeException ex) {
                log.warn("Weather forecast {} refresh failed", e.id, ex);
            }
        }
    }

    private void refresh(Entry e, String reason) {
        Instant now = Instant.now();
        var q = quotes.read(e.ticker, e.startDay, e.targetDay, now, reason != null);
        var market = Market.of(e.ticker);
        boolean finish = q.due() || reason != null;
        LocalDateTime finished = null;
        if (q.due()) {
            // Group overdue settlements by the trading day, even after a service restart.
            LocalTime close = market == Market.US ? LocalTime.of(16,0) : LocalTime.of(15,30);
            finished = q.day().atTime(close).atZone(market.zone).withZoneSameInstant(SEOUL).toLocalDateTime();
        } else if (finish) {
            finished = LocalDateTime.ofInstant(now, SEOUL);
        }
        int changed = db.update("""
                UPDATE tbl_stock_weather SET base_day=?,base_price=?,base_index=?,quote_day=?,
                price=?,index_value=?,finished_at=?,reason=? WHERE id=? AND finished_at IS NULL
                """, q.baseDay(), q.basePrice(), q.baseIndex(), q.day(), q.price(),
                q.indexValue(), finished, q.due() ? null : reason, e.id);
        if (reason != null) {
            require(changed == 1 && !q.due(), CONFLICT, "이미 만기 판정이 완료되었습니다.");
        }
    }
}
