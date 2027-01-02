package com.investment.portal.application.service.qa;

import com.investment.analyzer.market_analyzer.domain.repository.news.NewsMapper;
import com.investment.portal.application.dto.qa.MarketNewsRow;
import com.investment.portal.application.dto.qa.SecFilingRow;
import com.investment.portal.domain.repository.filing.SecFilingMapper;
import com.investment.portal.domain.repository.stock.StockResolveMapper;
import kwak.common.collector.CollectorGatewayClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 종목 연결 기사 → DB 키워드 → collector 온디맨드 크롤링 폴백, 그리고 공시 조회 전담 테스트. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MarketNewsLookupServiceTest {

    private static final LocalDate DATE = LocalDate.of(2026, 3, 11);

    @Mock NewsMapper newsMapper;
    @Mock CollectorGatewayClient collectorGatewayClient;
    @Mock StockResolveMapper stockResolveMapper;
    @Mock SecFilingMapper secFilingMapper;

    private MarketNewsLookupService svc() {
        return new MarketNewsLookupService(newsMapper, collectorGatewayClient, stockResolveMapper, secFilingMapper);
    }

    @BeforeEach
    void setUp() {
        when(stockResolveMapper.findKoreanNameByTicker("AAPL")).thenReturn(Optional.of("애플"));
        when(stockResolveMapper.findKoreanNameByTicker("005930.KS")).thenReturn(Optional.empty());
    }

    @Test
    void DB에서_찾으면_collector를_부르지_않는다() {
        MarketNewsRow row = MarketNewsRow.builder().title("애플 급락").source("Reuters").build();
        when(newsMapper.findByDateAndKeyword(eq(DATE), any(), anyList())).thenReturn(List.of(row));

        List<MarketNewsRow> result = svc().findNewsForDate("AAPL", "Apple Inc.", DATE);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getTitle()).isEqualTo("애플 급락");
        verifyNoInteractions(collectorGatewayClient);
    }

    @Test
    void 미국_종목은_약식_영문명_티커_한글명으로_찾고_다음날_새벽_마감시각을_기준으로_삼는다() {
        when(newsMapper.findByDateAndKeyword(any(), any(), anyList())).thenReturn(List.of(
                MarketNewsRow.builder().title("Apple shares fall").build()));

        svc().findNewsForDate("AAPL", "Apple Inc.", DATE);

        verify(newsMapper).findByDateAndKeyword(
                DATE, LocalDateTime.of(2026, 3, 12, 5, 0), List.of("Apple", "AAPL", "애플"));
    }

    @Test
    void 국내_종목은_종목명과_코드로_찾고_당일_15시30분_마감시각을_기준으로_삼는다() {
        when(newsMapper.findByDateAndKeyword(any(), any(), anyList())).thenReturn(List.of(
                MarketNewsRow.builder().title("삼성전자 급락").build()));

        svc().findNewsForDate("005930.KS", "삼성전자", DATE);

        verify(newsMapper).findByDateAndKeyword(
                DATE, LocalDateTime.of(2026, 3, 11, 15, 30), List.of("삼성전자", "005930"));
    }

    @Test
    void DB에_없으면_collector에_약식_영문명으로_온디맨드_크롤링을_요청한다() {
        when(newsMapper.findByDateAndKeyword(eq(DATE), any(), anyList())).thenReturn(List.of());
        CollectorGatewayClient.CrawlResult crawlResult = new CollectorGatewayClient.CrawlResult(
                true,
                List.of(new CollectorGatewayClient.CrawledArticle(
                        "Apple shares tumble", "Google News", "https://news.google.com/x",
                        "공급망 경고로 급락", "2026-03-11T14:30:00Z")),
                1);
        when(collectorGatewayClient.crawlOnDemand("Apple", "AAPL", DATE)).thenReturn(crawlResult);

        List<MarketNewsRow> result = svc().findNewsForDate("AAPL", "Apple Inc.", DATE);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getTitle()).isEqualTo("Apple shares tumble");
        assertThat(result.get(0).getContent()).isEqualTo("공급망 경고로 급락");
        verify(collectorGatewayClient).crawlOnDemand("Apple", "AAPL", DATE);
    }

    @Test
    void 쓸_만한_키워드가_없으면_DB는_건너뛰고_크롤링만_시도한다() {
        // 빈 키워드 목록이면 SQL 의 OR 괄호가 비어 문법 오류가 난다
        when(stockResolveMapper.findKoreanNameByTicker("F")).thenReturn(Optional.empty());
        when(collectorGatewayClient.crawlOnDemand(any(), any(), eq(DATE)))
                .thenReturn(new CollectorGatewayClient.CrawlResult(false, List.of(), 0));

        svc().findNewsForDate("F", "F", DATE);

        verify(newsMapper, never()).findByDateAndKeyword(any(), any(), anyList());
        verify(collectorGatewayClient).crawlOnDemand("F", "F", DATE);
    }

    // ── 종목 연결 기사 ────────────────────────────────────────────────────────────

    @Test
    void 종목_연결_기사가_있으면_키워드_검색과_크롤링을_하지_않는다() {
        when(newsMapper.findByDateAndTicker(eq(DATE), any(), eq("AAPL"), anyInt()))
                .thenReturn(List.of(MarketNewsRow.builder().title("Apple unveils").build()));

        List<MarketNewsRow> result = svc().findNewsForDate("AAPL", "Apple Inc.", DATE);

        assertThat(result).extracting(MarketNewsRow::getTitle).containsExactly("Apple unveils");
        verify(newsMapper).findByDateAndTicker(
                DATE, LocalDateTime.of(2026, 3, 12, 5, 0), "AAPL", MarketNewsLookupService.LINKED_NEWS_LIMIT);
        verify(newsMapper, never()).findByDateAndKeyword(any(), any(), anyList());
        verifyNoInteractions(collectorGatewayClient);
    }

    @Test
    void 종목_연결_기사가_없으면_키워드_검색으로_넘어간다() {
        when(newsMapper.findByDateAndTicker(any(), any(), anyString(), anyInt())).thenReturn(List.of());
        when(newsMapper.findByDateAndKeyword(eq(DATE), any(), anyList()))
                .thenReturn(List.of(MarketNewsRow.builder().title("애플 급락").build()));

        assertThat(svc().findNewsForDate("AAPL", "Apple Inc.", DATE))
                .extracting(MarketNewsRow::getTitle).containsExactly("애플 급락");
    }

    @Test
    void 종목_연결_기사_조회가_실패해도_키워드_검색으로_넘어간다() {
        when(newsMapper.findByDateAndTicker(any(), any(), anyString(), anyInt()))
                .thenThrow(new RuntimeException("Table 'news_article_ticker' doesn't exist"));
        when(newsMapper.findByDateAndKeyword(eq(DATE), any(), anyList()))
                .thenReturn(List.of(MarketNewsRow.builder().title("애플 급락").build()));

        assertThat(svc().findNewsForDate("AAPL", "Apple Inc.", DATE)).hasSize(1);
    }

    @Test
    void 국내_종목도_종목_연결_기사를_먼저_쓴다() {
        when(newsMapper.findByDateAndTicker(eq(DATE), any(), eq("005935.KS"), anyInt()))
                .thenReturn(List.of(MarketNewsRow.builder().title("삼성전자 급락").build()));

        List<MarketNewsRow> result = svc().findNewsForDate("005935.KS", "삼성전자우", DATE);

        assertThat(result).extracting(MarketNewsRow::getTitle).containsExactly("삼성전자 급락");
        verify(newsMapper).findByDateAndTicker(
                DATE, LocalDateTime.of(2026, 3, 11, 15, 30), "005935.KS", MarketNewsLookupService.LINKED_NEWS_LIMIT);
        verify(newsMapper, never()).findByDateAndKeyword(any(), any(), anyList());
        verifyNoInteractions(collectorGatewayClient);
    }

    // ── 공시 ─────────────────────────────────────────────────────────────────────

    @Test
    void 미국_종목의_그날_공시를_돌려준다() {
        SecFilingRow row = SecFilingRow.builder().form("8-K").items("2.02,9.01").eventType("EARNINGS").build();
        when(secFilingMapper.findByTickerAndDate("AAPL", DATE)).thenReturn(List.of(row));

        assertThat(svc().findFilingsForDate("AAPL", DATE)).containsExactly(row);
    }

    @Test
    void 국내_종목은_공시를_조회하지_않는다() {
        assertThat(svc().findFilingsForDate("005930.KS", DATE)).isEmpty();
        verifyNoInteractions(secFilingMapper);
    }

    @Test
    void 공시_조회가_실패해도_빈_목록() {
        when(secFilingMapper.findByTickerAndDate(any(), any())).thenThrow(new RuntimeException("no table"));

        assertThat(svc().findFilingsForDate("AAPL", DATE)).isEmpty();
    }

    @Test
    void DB와_크롤링_둘_다_없으면_빈_목록() {
        when(newsMapper.findByDateAndKeyword(eq(DATE), any(), anyList())).thenReturn(List.of());
        when(collectorGatewayClient.crawlOnDemand(any(), any(), eq(DATE)))
                .thenReturn(new CollectorGatewayClient.CrawlResult(false, List.of(), 0));

        assertThat(svc().findNewsForDate("AAPL", "Apple Inc.", DATE)).isEmpty();
    }

    @Test
    void collector_호출이_예외를_던져도_예외가_새지_않고_빈_목록으로_흡수된다() {
        when(newsMapper.findByDateAndKeyword(eq(DATE), any(), anyList())).thenReturn(List.of());
        when(collectorGatewayClient.crawlOnDemand(any(), any(), eq(DATE)))
                .thenThrow(new RuntimeException("timeout"));

        assertThat(svc().findNewsForDate("AAPL", "Apple Inc.", DATE)).isEmpty();
    }

    // ── 최근 소식 검색 ────────────────────────────────────────────────────────

    private static CollectorGatewayClient.SearchHit hit(String title) {
        return new CollectorGatewayClient.SearchHit("NEWS", 1L, title, null, "Reuters", null,
                "2026-12-18T06:30:00+09:00", List.of("AAPL"), null, null, 0.9);
    }

    @Test
    void 최근_소식은_종목과_기간을_걸어_검색하고_제목_없는_결과는_뺀다() {
        LocalDate from = LocalDate.of(2026, 12, 12);
        LocalDate to = LocalDate.of(2026, 12, 18);
        when(collectorGatewayClient.search(any())).thenReturn(List.of(hit("Apple unveils"), hit(" "), hit(null)));

        List<CollectorGatewayClient.SearchHit> result = svc().searchStockNews("AAPL", "애플 요즘 무슨 일", from, to);

        assertThat(result).extracting(CollectorGatewayClient.SearchHit::title).containsExactly("Apple unveils");
        verify(collectorGatewayClient).search(new CollectorGatewayClient.SearchRequest(
                "애플 요즘 무슨 일", List.of(), List.of("AAPL"), from, to, List.of(),
                MarketNewsLookupService.SEARCH_LIMIT));
    }

    @Test
    void 국내_종목은_검색하지_않는다() {
        assertThat(svc().searchStockNews("005930.KS", "삼성전자 요즘", DATE, DATE)).isEmpty();
        verifyNoInteractions(collectorGatewayClient);
    }

    @Test
    void 검색이_실패하면_빈_목록() {
        when(collectorGatewayClient.search(any())).thenThrow(new RuntimeException("503"));

        assertThat(svc().searchStockNews("AAPL", "애플", DATE, DATE)).isEmpty();
    }
}
