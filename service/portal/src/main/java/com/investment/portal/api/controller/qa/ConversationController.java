package com.investment.portal.api.controller.qa;

import com.fasterxml.jackson.databind.ObjectMapper;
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

    public record Turn(@NotBlank @Size(max=10000) String question,
                       @NotBlank @Size(max=100000) String answer,
                       Long portfolioId, @Size(max=100) String scope,
                       @Size(max=200) String analysis, @Size(max=10) List<Source> sources,
                       MarketQuestionFollowUp followUp) {}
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

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@AuthenticationPrincipal String userId, @PathVariable UUID id) throws IOException {
        return ResponseUtil.success(withSchema(() -> db.update(
                "DELETE FROM tbl_assistant_turn WHERE owner_id=? AND conversation_id=?", userId, id.toString())));
    }
}
