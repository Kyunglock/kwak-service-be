package com.investment.portal.api.controller.portfolio;

import com.fasterxml.jackson.databind.ObjectMapper;
import kwak.common.util.ResponseUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/portfolios/{portfolioId}/layout")
public class PortfolioLayoutController {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private static final Set<String> REQUIRED = Set.of("summary", "trend", "allocation", "stocks", "history");
    private static final Set<String> OPTIONAL = Set.of("dividends", "monthlyDividends", "stockAllocation", "currencyAllocation", "stockDetail");

    public record Card(String i, int x, int y, int w, int h, boolean hidden) {}
    public record Layout(int cols, List<Card> cards) {
        boolean valid() {
            if ((cols != 2 && cols != 6 && cols != 12) || cards == null) return false;
            var missing = new HashSet<>(REQUIRED);
            missing.addAll(OPTIONAL);
            for (Card c : cards) {
                if (c == null || !missing.remove(c.i) || c.x < 0 || c.x >= cols || c.y < 0 || c.y > 5000
                        || c.w < (cols == 2 ? 1 : 3) || c.w > cols - c.x
                        || c.h < ("summary".equals(c.i) ? 3 : 6) || c.h > 1000) return false;
            }
            return OPTIONAL.containsAll(missing);
        }
    }

    // This portal does not run Flyway. Bootstrap only on MySQL's missing-table error.
    private <T> T withSchema(Supplier<T> query) throws IOException {
        try {
            return query.get();
        } catch (BadSqlGrammarException ex) {
            if (ex.getSQLException().getErrorCode() != 1146) throw ex;
            db.execute(new ClassPathResource("db/migration/V14__portfolio_layout.sql")
                    .getContentAsString(StandardCharsets.UTF_8));
            return query.get();
        }
    }

    @GetMapping
    public ResponseEntity<?> get(@AuthenticationPrincipal String userId, @PathVariable long portfolioId)
            throws IOException {
        var rows = withSchema(() -> db.queryForList("""
                SELECT l.layout_json FROM tbl_portfolio p
                LEFT JOIN tbl_portfolio_layout l ON l.portfolio_id=p.portfolio_id AND l.owner_id=p.user_id
                WHERE p.portfolio_id=? AND BINARY p.user_id=BINARY ? AND p.use_yn='Y'
                """, String.class, portfolioId, userId));
        if (rows.isEmpty()) return ResponseUtil.notFound("포트폴리오를 찾을 수 없습니다.");
        String value = rows.get(0);
        return ResponseUtil.success(value == null ? null : json.readValue(value, Layout.class));
    }

    @PutMapping
    public ResponseEntity<?> save(@AuthenticationPrincipal String userId, @PathVariable long portfolioId,
                                  @RequestBody Layout layout,
                                  @RequestParam(defaultValue = "false") boolean initial) throws IOException {
        if (!layout.valid()) return ResponseUtil.badRequest("카드 배치가 올바르지 않습니다.");
        String value = json.writeValueAsString(layout);
        String update = initial ? "layout_json=layout_json" : "layout_json=?";
        String sql = """
                INSERT INTO tbl_portfolio_layout (portfolio_id, owner_id, layout_json)
                SELECT p.portfolio_id, p.user_id, ? FROM tbl_portfolio p
                WHERE p.portfolio_id=? AND BINARY p.user_id=BINARY ? AND p.use_yn='Y'
                ON DUPLICATE KEY UPDATE
                """ + update;
        withSchema(() -> initial ? db.update(sql, value, portfolioId, userId)
                : db.update(sql, value, portfolioId, userId, value));
        return get(userId, portfolioId);
    }
}
