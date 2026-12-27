package com.investment.portal.api.controller.portfolio;

import com.investment.analyzer.market_analyzer.domain.repository.news.NewsMapper;
import java.time.LocalDate;
import java.time.ZoneId;
import kwak.common.util.ResponseUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/portfolios")
public class PortfolioBriefingController {
    private final NewsMapper newsMapper;

    public record Article(String ticker, String title, String source, String url, String date) {}

    @GetMapping("/{portfolioId}/briefing-news")
    public ResponseEntity<?> news(@AuthenticationPrincipal String userId, @PathVariable Long portfolioId,
                                  @RequestParam LocalDate start, @RequestParam LocalDate end) {
        var today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        if (userId == null || end.isAfter(today) || start.isBefore(today.minusDays(89)) || start.isAfter(end)) {
            return ResponseEntity.badRequest().build();
        }
        var articles = newsMapper.findHoldingNews(userId, portfolioId, start.atStartOfDay(), end.plusDays(1).atStartOfDay())
                .stream().filter(row -> row.title() != null && row.publishedAt() != null)
                .map(row -> new Article(row.ticker(), row.title(), row.source(), row.url(), row.publishedAt().toLocalDate().toString()))
                .toList();
        return ResponseUtil.success(articles);
    }
}
