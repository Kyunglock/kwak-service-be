package com.investment.portal.api.controller.portfolio;

import com.investment.analyzer.market_analyzer.domain.repository.news.NewsMapper;
import com.investment.portal.application.service.trade.StockResolver;
import com.investment.portal.application.dto.qa.HoldingCatalystRow;
import java.util.List;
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
    private final StockResolver resolver;

    public record StockAnalysis(StockResolver.Resolution stock, List<Catalyst> items) {}

    @GetMapping("/stock-catalysts")
    public ResponseEntity<?> stockCatalysts(@AuthenticationPrincipal String userId, @RequestParam String query) {
        if (userId == null || query.isBlank() || query.length() > 80) return ResponseEntity.badRequest().build();
        var stock = resolver.resolve(query.trim(), null);
        var items = stock.isResolved() ? toCatalysts(newsMapper.findStockCatalysts(stock.stockCd())) : List.<Catalyst>of();
        return ResponseUtil.success(new StockAnalysis(stock, items));
    }

    public record Article(String ticker, String title, String source, String url, String date) {}

    /** type: POSITIVE(호재) / NEGATIVE(악재), impact: 1(낮음) ~ 3(높음) */
    public record Catalyst(String ticker, String name, String type, String title, String detail,
                           int impact, String baseDt) {}

    @GetMapping("/{portfolioId}/briefing-news")
    public ResponseEntity<?> news(@AuthenticationPrincipal String userId, @PathVariable Long portfolioId,
                                  @RequestParam LocalDate start, @RequestParam LocalDate end) {
        if (!valid(userId, start, end)) return ResponseEntity.badRequest().build();
        var articles = newsMapper.findHoldingNews(userId, portfolioId, start.atStartOfDay(), end.plusDays(1).atStartOfDay())
                .stream().filter(row -> row.title() != null && row.publishedAt() != null)
                .map(row -> new Article(row.ticker(), row.title(), row.source(), row.url(), row.publishedAt().toLocalDate().toString()))
                .toList();
        return ResponseUtil.success(articles);
    }

    /** 저장된 호재/악재는 브리핑 기간과 관계없이 종목별 최신 분석분을 보여 준다. */
    @GetMapping("/{portfolioId}/briefing-catalysts")
    public ResponseEntity<?> catalysts(@AuthenticationPrincipal String userId, @PathVariable Long portfolioId) {
        if (userId == null) return ResponseEntity.badRequest().build();
        return ResponseUtil.success(toCatalysts(newsMapper.findHoldingCatalysts(userId, portfolioId)));
    }

    private List<Catalyst> toCatalysts(List<HoldingCatalystRow> items) {
        return items.stream()
                .filter(row -> row.title() != null && !row.title().isBlank())
                .map(row -> new Catalyst(row.ticker(), row.name(), row.catalystType(), row.title(), row.detail(),
                        row.impact() == null ? 2 : row.impact(), row.baseDt() == null ? null : row.baseDt().toString()))
                .toList();
    }

    private static boolean valid(String userId, LocalDate start, LocalDate end) {
        var today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        return userId != null && !end.isAfter(today) && !start.isBefore(today.minusDays(89)) && !start.isAfter(end);
    }
}
