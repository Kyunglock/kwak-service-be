package com.investment.portal.application.service.qa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.investment.analyzer.market_analyzer.domain.repository.news.NewsMapper;
import com.investment.portal.application.dto.qa.HoldingNewsRow;
import kwak.common.ai.AiGatewayClient;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class HoldingsNewsServiceTest {
    private final NewsMapper mapper = mock(NewsMapper.class);
    private final AiGatewayClient ai = mock(AiGatewayClient.class);
    private final HoldingsNewsService service = new HoldingsNewsService(mapper, ai, new ObjectMapper());

    @Test
    void 조회가_실패하면_요약_없이_재시도를_안내한다() {
        when(mapper.findHoldingNews(eq("user"), eq(1L), any(), any()))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("DB failure"));
        var result = service.answer("user", 1L);
        assertThat(result.answer()).contains("다시 시도").doesNotContain("DB failure");
        assertThat(result.sources()).isEmpty();
        verifyNoInteractions(ai);
    }

    private HoldingNewsRow row(String ticker, String title) {
        return new HoldingNewsRow(ticker, null, title, null, "Reuters",
                "https://example.org/" + ticker, LocalDateTime.now());
    }

    @Test
    void 한_번의_조회와_한_번의_요약으로_보유_종목별_소식을_보여준다() {
        when(mapper.findHoldingNews(eq("user"), eq(42L), any(), any())).thenReturn(List.of(
                row("AAPL", "Apple news"), row("AAPL", "More news"), row("ANT", "Anthropic news"),
                row("GOOG", "Google news"), row("MSFT", null)));
        when(ai.chat(anyString(), anyString())).thenReturn(new AiGatewayClient.ChatResponse(
                """
                {"AAPL":"애플 소식","ANT":"앤트로픽 소식","GOOG":"구글 소식","MSFT":"없는 소식","OTHER":"외부"}
                """, 0, 0));
        var result = service.answer("user", 42L);
        assertThat(result.answer()).contains("애플 소식", "앤트로픽 소식", "구글 소식", "기사가 없는 종목", "MSFT")
                .doesNotContain("없는 소식", "외부");
        assertThat(result.sources()).hasSize(2);
        var time = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(mapper).findHoldingNews(eq("user"), eq(42L), time.capture(), time.capture());
        assertThat(time.getAllValues().get(0).plusHours(24)).isEqualTo(time.getValue());
        verify(ai).chat(anyString(), anyString());
        verifyNoMoreInteractions(ai, mapper);
    }

    @Test
    void 보유_종목이나_기사가_없으면_AI를_부르지_않는다() {
        when(mapper.findHoldingNews(eq("user"), eq(1L), any(), any())).thenReturn(List.of(row("ANT", null)));
        assertThat(service.answer("user", 1L).answer()).contains("ANT", "기사가 없는 종목");
        assertThat(service.answer("other", 1L).answer()).contains("찾지 못했어요").doesNotContain("ANT");
        verifyNoInteractions(ai);
    }

    @Test
    void 뉴스가_있는_종목이_30개를_넘어도_한번에_전부_요청한다() {
        var rows = java.util.stream.IntStream.rangeClosed(1, 31)
                .mapToObj(i -> row("T" + i, "Headline " + i)).toList();
        when(mapper.findHoldingNews(eq("user"), eq(1L), any(), any())).thenReturn(rows);
        when(ai.chat(anyString(), anyString())).thenReturn(new AiGatewayClient.ChatResponse("{}", 0, 0));
        var result = service.answer("user", 1L);
        verify(ai).chat(anyString(), contains("Headline 31"));
        verifyNoMoreInteractions(ai);
        assertThat(result.answer()).contains("Headline 31");
        assertThat(result.sources()).hasSize(2);
    }

    @Test
    void 요약이_실패해도_기사_제목을_보여준다() {
        when(mapper.findHoldingNews(eq("user"), eq(1L), any(), any())).thenReturn(List.of(row("ANT", "Headline")));
        when(ai.chat(anyString(), anyString())).thenThrow(new RuntimeException());
        assertThat(service.answer("user", 1L).answer()).contains("기사 제목", "Headline");
    }

    @Test void singleHoldingGetsBodyAndMultipleHoldingsStayBrief() {
        var article = new HoldingNewsRow("AAPL", null, "News", "a".repeat(350) + "details",
                "Source", "https://example.org/a", LocalDateTime.now());
        when(mapper.findHoldingNews(eq("user"), eq(1L), any(), any())).thenReturn(List.of(article));
        when(mapper.findHoldingNews(eq("user"), eq(2L), any(), any())).thenReturn(List.of(article, row("MSFT", "Other")));
        when(ai.chat(anyString(), anyString())).thenReturn(new AiGatewayClient.ChatResponse("{}", 0, 0));
        service.answer("user", 1L);
        verify(ai).chat(contains("3~5문장"), contains("details"));
        service.answer("user", 2L);
        verify(ai).chat(contains("한 문장"), org.mockito.ArgumentMatchers.<String>argThat(s -> !s.contains("details")));
        var result = service.answer("user", 2L, true, "AAPL");
        verify(ai).chat(contains("5~8문장"), contains("details"));
        assertThat(result.answer()).contains("기사 발췌").doesNotContain("MSFT");
        assertThat(service.answer("user", 2L, true, "OTHER").sources()).isEmpty();
        verifyNoMoreInteractions(ai);
    }
}
