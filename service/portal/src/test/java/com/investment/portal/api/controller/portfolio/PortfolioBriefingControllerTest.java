package com.investment.portal.api.controller.portfolio;

import com.investment.analyzer.market_analyzer.domain.repository.news.NewsMapper;
import com.investment.portal.api.controller.portfolio.PortfolioBriefingController.Catalyst;
import com.investment.portal.application.dto.qa.HoldingCatalystRow;
import kwak.common.application.dto.RokResponse;
import org.junit.jupiter.api.Test;
import com.investment.portal.application.service.trade.StockResolver;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PortfolioBriefingControllerTest {
    final NewsMapper mapper = mock(NewsMapper.class);
    final StockResolver resolver = mock(StockResolver.class);
    final PortfolioBriefingController api = new PortfolioBriefingController(mapper, resolver);

    @Test void previewWithoutHoldingsUsesOnlyResolvedTicker() {
        var stock = new StockResolver.Resolution("AAPL", "애플", List.of());
        when(resolver.resolve("애플", null)).thenReturn(stock);
        when(mapper.findStockCatalysts("AAPL")).thenReturn(List.of(
                new HoldingCatalystRow("AAPL", "애플", "POSITIVE", "성장", null, 3, today)));
        var body = (RokResponse<?>) api.stockCatalysts("alice", "애플").getBody();
        var result = (PortfolioBriefingController.StockAnalysis) body.getData();
        assertEquals("성장", result.items().get(0).title());
        verify(mapper).findStockCatalysts("AAPL");
        verifyNoMoreInteractions(mapper);
    }

    @Test void noLookupForAnonymousOrAmbiguousQueries() {
        assertEquals(400, api.stockCatalysts(null, "AAPL").getStatusCode().value());
        assertEquals(400, api.stockCatalysts("alice", " ").getStatusCode().value());
        verifyNoInteractions(resolver);
        when(resolver.resolve("삼성", null)).thenReturn(new StockResolver.Resolution(null, null, List.of()));
        api.stockCatalysts("alice", "삼성");
        verifyNoInteractions(mapper);
    }
    final LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));

    @Test void returnsCatalystsWithDefaultsAndSkipsBlankTitles() {
        when(mapper.findHoldingCatalysts("alice", 1L)).thenReturn(List.of(
                new HoldingCatalystRow("AAPL", "애플", "POSITIVE", "실적 상회", "설명", 3, today),
                new HoldingCatalystRow("AAPL", "애플", "NEGATIVE", " ", null, 1, today),
                new HoldingCatalystRow("NVDA", null, "NEGATIVE", "수출 규제", null, null, null)));
        var body = (RokResponse<?>) api.catalysts("alice", 1L).getBody();
        assertEquals(List.of(
                new Catalyst("AAPL", "애플", "POSITIVE", "실적 상회", "설명", 3, today.toString()),
                new Catalyst("NVDA", null, "NEGATIVE", "수출 규제", null, 2, null)), body.getData());
    }

    @Test void rejectsAnonymousBeforeQuerying() {
        assertEquals(400, api.catalysts(null, 1L).getStatusCode().value());
        verifyNoInteractions(mapper);
    }
}
