package com.investment.portal.application.service.qa;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public final class ReviewedQuestions {
    private ReviewedQuestions() {}
    public record Rule(String question, String intent) {}

    // 삭제된 대화의 예시는 함께 사라진다. 다른 사용자의 질문은 검색하지 않는다.
    public static List<Rule> list(JdbcTemplate db, String owner) {
        return db.query("""
                SELECT LEFT(JSON_UNQUOTE(JSON_EXTRACT(payload,'$.question')),500),
                       JSON_UNQUOTE(JSON_EXTRACT(payload,'$.decision'))
                FROM tbl_assistant_turn WHERE owner_id=?
                  AND JSON_UNQUOTE(JSON_EXTRACT(payload,'$.decision')) NOT IN ('IGNORE','PENDING','null')
                ORDER BY turn_id DESC LIMIT 150
                """, (rs, n) -> new Rule(rs.getString(1), rs.getString(2)), owner);
    }

    private static Set<String> pairs(String text) {
        String value = text.toLowerCase(Locale.ROOT).replaceAll("[^가-힣a-z0-9]", "");
        return IntStream.range(0, value.length() - 1).mapToObj(i -> value.substring(i, i + 2))
                .collect(Collectors.toSet());
    }

    static String hints(List<Rule> rules, String question) {
        var target = pairs(question);
        if (target.isEmpty()) return "";
        record Match(Rule rule, double score) {}
        return rules.stream().map(rule -> {
            var tokens = pairs(rule.question());
            long shared = tokens.stream().filter(target::contains).count();
            return new Match(rule, 2.0 * shared / (target.size() + tokens.size()));
        }).filter(m -> m.score() >= 0.4)
          .sorted(Comparator.comparingDouble(Match::score).reversed()).limit(3)
          .map(m -> m.rule().intent() + " — " + m.rule().question().replaceAll("\\s+", " "))
          .collect(Collectors.joining("\n"));
    }
}
