package com.investment.portal.api.controller.qa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.investment.portal.application.service.qa.ReviewedQuestions;
import com.investment.portal.application.dto.qa.MarketQuestionFollowUp;
import com.investment.portal.application.dto.qa.MarketQuestionResponse.Source;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kwak.common.util.ResponseUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/v1/qa/conversations")
@RequiredArgsConstructor
public class ConversationController {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public enum Vote { UP, DOWN, NONE }
    public enum Decision { PORTFOLIO_OVERVIEW, HOLDINGS_NEWS, MARKET_BRIEFING, STOCK_NEWS, DAY_NEWS, PERIOD_RETURN, DIVIDEND_SUMMARY, PERIOD_HIGH_LOW, MAX_DROP_DAY, MAX_GAIN_DAY, IGNORE, PENDING }
    public record News(@NotBlank @Size(max=500) String query, boolean holdings,
                       @Size(max=40) String ticker, boolean detailed) {}
    public record Context(@jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(365) int days,
                          @Size(max=40) String focus, @Size(max=40) String purpose) {}

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties("decision")
    public record Turn(@NotBlank @Size(max=10000) String question,
                       @NotBlank @Size(max=100000) String answer,
                       Long portfolioId, @Size(max=100) String scope,
                       @Size(max=200) String analysis, @Size(max=10) List<Source> sources,
                       MarketQuestionFollowUp followUp, UUID replyId, @Size(max=60) String intent,
                       boolean failed, @Valid Context context, Vote vote, @Valid News news) {
        public Turn(String question, String answer, Long portfolioId, String scope, String analysis,
                    List<Source> sources, MarketQuestionFollowUp followUp) {
            this(question, answer, portfolioId, scope, analysis, sources, followUp, null, null, false, null, null, null);
        }
    }
    public record Summary(String id, String question, long timestamp) {}

    private <T> T withSchema(Supplier<T> query) throws IOException {
        try {
            return query.get();
        } catch (BadSqlGrammarException ex) {
            if (ex.getSQLException().getErrorCode() != 1146) throw ex;
            db.execute(new ClassPathResource("db/migration/V15__assistant_turn.sql")
                    .getContentAsString(StandardCharsets.UTF_8));
            return query.get();
        }
    }

    @GetMapping
    public ResponseEntity<?> list(@AuthenticationPrincipal String userId) throws IOException {
        return ResponseUtil.success(withSchema(() -> db.query("""
                SELECT conversation_id, JSON_UNQUOTE(JSON_EXTRACT(payload,'$.question')), created_at
                FROM tbl_assistant_turn WHERE owner_id=? ORDER BY turn_id DESC
                """, (rs, n) -> new Summary(rs.getString(1), rs.getString(2),
                rs.getTimestamp(3).getTime()), userId)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> read(@AuthenticationPrincipal String userId, @PathVariable UUID id) throws IOException {
        var rows = withSchema(() -> db.queryForList("""
                SELECT payload FROM tbl_assistant_turn WHERE owner_id=? AND conversation_id=? ORDER BY turn_id
                """, String.class, userId, id.toString()));
        if (rows.isEmpty()) return ResponseUtil.notFound("대화를 찾을 수 없습니다.");
        var result = new ArrayList<Turn>();
        for (String row : rows) result.add(json.readValue(row, Turn.class));
        return ResponseUtil.success(result);
    }

    @PostMapping("/{id}")
    public ResponseEntity<?> append(@AuthenticationPrincipal String userId, @PathVariable UUID id,
                                    @Valid @RequestBody Turn turn) throws IOException {
        if (turn.vote() != null) return ResponseUtil.badRequest("평가는 답변 저장 후 등록해 주세요.");
        if (turn.sources() != null && turn.sources().stream().anyMatch(source -> source == null ||
                (source.url() != null && !source.url().matches("https?://.+")))) {
            return ResponseUtil.badRequest("출처 주소가 올바르지 않습니다.");
        }
        String value = json.writeValueAsString(turn);
        if (value.length() > 150000) return ResponseUtil.badRequest("대화가 너무 깁니다.");
        withSchema(() -> db.update("INSERT INTO tbl_assistant_turn (owner_id, conversation_id, payload) VALUES (?,?,?)",
                userId, id.toString(), value));
        return ResponseUtil.success(id);
    }

    @PostMapping("/{id}/feedback/{replyId}")
    public ResponseEntity<?> feedback(@AuthenticationPrincipal String userId, @PathVariable UUID id,
                                      @PathVariable UUID replyId, @RequestParam Vote vote) throws IOException {
        int changed = withSchema(() -> db.update("""
                UPDATE tbl_assistant_turn SET payload=JSON_SET(payload,'$.vote',?)
                WHERE owner_id=? AND conversation_id=? AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.replyId'))=?
                """, vote.name(), userId, id.toString(), replyId.toString()));
        return changed == 0 ? ResponseUtil.notFound("답변을 찾지 못했습니다.") : ResponseUtil.success(vote);
    }

    @GetMapping("/popular")
    public ResponseEntity<?> popular() throws IOException {
        return ResponseUtil.success(withSchema(() -> db.queryForList("""
                SELECT CAST(JSON_UNQUOTE(JSON_EXTRACT(payload,'$.intent')) AS CHAR CHARACTER SET utf8mb4) COLLATE utf8mb4_bin AS topic
                FROM tbl_assistant_turn
                WHERE created_at >= CURRENT_TIMESTAMP - INTERVAL 30 DAY
                  AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.failed')) = 'false'
                GROUP BY topic
                HAVING topic IN ('daily','profit','habits','hold','SPY','QQQ','STOCK_NEWS','DIVIDEND_SUMMARY')
                   AND COUNT(DISTINCT owner_id) >= 3
                ORDER BY COUNT(DISTINCT owner_id) DESC, topic
                """, String.class)));
    }

    @GetMapping("/rules")
    public ResponseEntity<?> rules(@AuthenticationPrincipal String userId) throws IOException {
        return ResponseUtil.success(withSchema(() -> ReviewedQuestions.list(db, userId)));
    }

    public record Review(long id, String question, String answer, String intent, boolean failed,
                         String vote, String decision, String nextQuestion, String nextIntent, long timestamp) {}

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/reviews")
    public ResponseEntity<?> reviews(@RequestParam(defaultValue="0") long before) throws IOException {
        // 매매 확인 내역은 관리자 검토 대상과 후속 질문 양쪽에서 제외한다.
        return ResponseUtil.success(withSchema(() -> db.query("""
                SELECT t.turn_id, JSON_UNQUOTE(JSON_EXTRACT(t.payload,'$.question')),
                       LEFT(JSON_UNQUOTE(JSON_EXTRACT(t.payload,'$.answer')),500),
                       NULLIF(JSON_UNQUOTE(JSON_EXTRACT(t.payload,'$.intent')), 'null'),
                       JSON_UNQUOTE(JSON_EXTRACT(t.payload,'$.failed')),
                       JSON_UNQUOTE(JSON_EXTRACT(t.payload,'$.vote')),
                       JSON_UNQUOTE(JSON_EXTRACT(t.payload,'$.decision')),
                       JSON_UNQUOTE(JSON_EXTRACT(r.payload,'$.question')),
                       NULLIF(JSON_UNQUOTE(JSON_EXTRACT(r.payload,'$.intent')), 'null'), t.created_at
                FROM tbl_assistant_turn t LEFT JOIN tbl_assistant_turn r ON r.turn_id=(
                    SELECT MIN(n.turn_id) FROM tbl_assistant_turn n
                    WHERE n.owner_id=t.owner_id AND n.conversation_id=t.conversation_id AND n.turn_id>t.turn_id)
                    AND COALESCE(JSON_UNQUOTE(JSON_EXTRACT(r.payload,'$.intent')), '') <> 'TRADE_SAVED'
                WHERE COALESCE(JSON_UNQUOTE(JSON_EXTRACT(t.payload,'$.intent')), '') <> 'TRADE_SAVED'
                  AND (?=0 OR t.turn_id<?) AND (
                    JSON_UNQUOTE(JSON_EXTRACT(t.payload,'$.failed')) IN ('true','1')
                    OR JSON_UNQUOTE(JSON_EXTRACT(t.payload,'$.vote')) IN ('UP','DOWN')
                    OR JSON_EXTRACT(t.payload,'$.decision') IS NOT NULL)
                ORDER BY t.turn_id DESC LIMIT 50
                """, (rs, n) -> new Review(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                "true".equals(rs.getString(5)) || "1".equals(rs.getString(5)), rs.getString(6), rs.getString(7),
                rs.getString(8), rs.getString(9), rs.getTimestamp(10).getTime()), before, before)));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/reviews/{turnId}")
    public ResponseEntity<?> decide(@PathVariable long turnId, @RequestParam Decision decision) throws IOException {
        int changed = withSchema(() -> db.update("""
                UPDATE tbl_assistant_turn SET payload=JSON_SET(payload,'$.decision',?)
                WHERE turn_id=? AND (JSON_UNQUOTE(JSON_EXTRACT(payload,'$.failed')) IN ('true','1')
                    OR JSON_UNQUOTE(JSON_EXTRACT(payload,'$.vote')) IN ('UP','DOWN')
                    OR JSON_EXTRACT(payload,'$.decision') IS NOT NULL)
                """, decision.name(), turnId));
        return changed == 0 ? ResponseUtil.notFound("검토할 답변이 없습니다.") : ResponseUtil.success(decision);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@AuthenticationPrincipal String userId, @PathVariable UUID id) throws IOException {
        return ResponseUtil.success(withSchema(() -> db.update(
                "DELETE FROM tbl_assistant_turn WHERE owner_id=? AND conversation_id=?", userId, id.toString())));
    }
}
