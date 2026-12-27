package com.investment.portal.api.controller.portfolio;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Supplier;
import kwak.common.util.ResponseUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/portfolios/{portfolioId}/briefings")
public class BriefingHistoryController {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public record Section(String label, String text, String note) {}
    public record Snapshot(LocalDate start, LocalDate end, List<Section> sections,
                           List<PortfolioBriefingController.Article> news) {
        boolean valid() {
            return start != null && end != null && !end.isBefore(start) && !end.isAfter(start.plusDays(89))
                    && sections != null && sections.size() <= 10 && (news == null || news.size() <= 6)
                    && sections.stream().allMatch(s -> s != null && s.label != null && s.text != null)
                    && (news == null || news.stream().allMatch(a -> a != null && a.title() != null));
        }
    }
    public record Entry(long id, String savedAt, Snapshot snapshot) {}

    private <T> T withSchema(Supplier<T> query) throws IOException {
        try {
            return query.get();
        } catch (BadSqlGrammarException ex) {
            if (ex.getSQLException().getErrorCode() != 1146) throw ex;
            db.execute(new ClassPathResource("db/migration/V16__portfolio_briefing.sql")
                    .getContentAsString(StandardCharsets.UTF_8));
            return query.get();
        }
    }

    @PostMapping
    public ResponseEntity<?> save(@AuthenticationPrincipal String userId, @PathVariable long portfolioId,
                                  @RequestBody Snapshot snapshot) throws IOException {
        if (!snapshot.valid()) return ResponseEntity.badRequest().build();
        String value = json.writeValueAsString(snapshot);
        if (value.length() > 32000) return ResponseEntity.badRequest().build();
        var savedAt = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        int written = withSchema(() -> db.update("""
                INSERT INTO tbl_portfolio_briefing (portfolio_id, owner_id, snapshot_json, fingerprint, saved_at)
                SELECT p.portfolio_id, p.user_id, ?, UNHEX(SHA2(?, 256)), ?
                FROM tbl_portfolio p
                WHERE p.portfolio_id=? AND BINARY p.user_id=BINARY ? AND p.use_yn='Y'
                ON DUPLICATE KEY UPDATE saved_at=saved_at
                """, value, value, savedAt, portfolioId, userId));
        // A no-op duplicate may also report zero affected rows.
        if (written == 0 && !Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM tbl_portfolio_briefing
                WHERE portfolio_id=? AND BINARY owner_id=BINARY ? AND fingerprint=UNHEX(SHA2(?, 256)))
                """, Boolean.class, portfolioId, userId, value))) {
            return ResponseEntity.notFound().build();
        }
        return ResponseUtil.success(true);
    }

    @GetMapping
    public ResponseEntity<?> list(@AuthenticationPrincipal String userId, @PathVariable long portfolioId,
                                  @RequestParam(defaultValue = "9223372036854775807") long before) throws IOException {
        return ResponseUtil.success(withSchema(() -> db.query("""
                SELECT b.id, b.saved_at, b.snapshot_json FROM tbl_portfolio_briefing b
                JOIN tbl_portfolio p ON p.portfolio_id=b.portfolio_id AND BINARY p.user_id=BINARY b.owner_id
                WHERE b.portfolio_id=? AND BINARY b.owner_id=BINARY ? AND p.use_yn='Y' AND b.id < ?
                ORDER BY b.id DESC LIMIT 10
                """, (rs, i) -> {
                    try {
                        return new Entry(rs.getLong(1), rs.getString(2), json.readValue(rs.getString(3), Snapshot.class));
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                }, portfolioId, userId, before)));
    }
}
