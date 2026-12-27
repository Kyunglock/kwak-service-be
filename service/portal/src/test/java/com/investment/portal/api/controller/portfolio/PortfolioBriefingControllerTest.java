package com.investment.portal.api.controller.portfolio;

import com.investment.analyzer.market_analyzer.domain.repository.news.NewsMapper;
import com.investment.portal.api.controller.portfolio.PortfolioBriefingController.Catalyst;
import com.investment.portal.application.dto.qa.HoldingCatalystRow;
import kwak.common.application.dto.RokResponse;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PortfolioBriefingControllerTest {
    final NewsMapper mapper = mock(NewsMapper.class);
    final PortfolioBriefingController api = new PortfolioBriefingController(mapper);
    final LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));

    @Test void returnsCatalystsWithDefaultsAndSkipsBlankTitles() {
        when(mapper.findHoldingCatalysts("alice", 1L, today.minusDays(1), today)).thenReturn(List.of(
                new HoldingCatalystRow("AAPL", "애플", "POSITIVE", "실적 상회", "설명", 3, today),
                new HoldingCatalystRow("AAPL", "애플", "NEGATIVE", " ", null, 1, today),
                new HoldingCatalystRow("NVDA", null, "NEGATIVE", "수출 규제", null, null, null)));
        var body = (RokResponse<?>) api.catalysts("alice", 1L, today.minusDays(1), today).getBody();
        assertEquals(List.of(
                new Catalyst("AAPL", "애플", "POSITIVE", "실적 상회", "설명", 3, today.toString()),
                new Catalyst("NVDA", null, "NEGATIVE", "수출 규제", null, 2, null)), body.getData());
    }

    @Test void rejectsInvalidRequestsBeforeQuerying() {
        assertEquals(400, api.catalysts(null, 1L, today, today).getStatusCode().value());
        assertEquals(400, api.catalysts("alice", 1L, today, today.plusDays(1)).getStatusCode().value());
        assertEquals(400, api.catalysts("alice", 1L, today.minusDays(90), today).getStatusCode().value());
        assertEquals(400, api.catalysts("alice", 1L, today, today.minusDays(1)).getStatusCode().value());
        verifyNoInteractions(mapper);
    }
}
