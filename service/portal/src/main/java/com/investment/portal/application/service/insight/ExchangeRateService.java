package com.investment.portal.application.service.insight;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;

@Service
@Slf4j
@RequiredArgsConstructor
public class ExchangeRateService {
    private final JdbcTemplate db;

    public record Quote(double rate, Instant observedAt) {}

    public Optional<Quote> latest() {
        try {
            return db.query("""
                    SELECT rate, observed_epoch FROM exchange_rate_latest
                    WHERE pair = 'USDKRW' AND rate > 0
                    """, (rs, row) -> new Quote(rs.getDouble(1), Instant.ofEpochSecond(rs.getLong(2))))
                    .stream().findFirst();
        } catch (DataAccessException ex) {
            log.warn("USD/KRW unavailable: {}", ex.getMessage());
            return Optional.empty();
        }
    }
}
