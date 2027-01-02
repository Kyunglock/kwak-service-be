package com.investment.portal.application.service.qa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.investment.analyzer.market_analyzer.application.dto.news.MarketBriefingResponse;
import com.investment.analyzer.market_analyzer.application.service.news.NewsService;
import com.investment.analyzer.market_analyzer.domain.entity.dividend.DividendHistory;
import com.investment.analyzer.market_analyzer.domain.repository.dividend.DividendHistoryMapper;
import com.investment.portal.application.dto.qa.MarketNewsRow;
import com.investment.portal.application.dto.qa.MarketQuestionRequest;
import com.investment.portal.application.dto.qa.MarketQuestionFollowUp;
import com.investment.portal.application.dto.qa.MarketQuestionResponse;
import com.investment.portal.application.dto.qa.SecFilingRow;
import com.investment.portal.application.dto.stock.StockPriceMoveRow;
import com.investment.portal.application.service.trade.StockResolver;
import com.investment.portal.domain.entity.history.stockPrice.StockPriceHistory;
import com.investment.portal.domain.repository.stock.StockAliasMapper;
import com.investment.portal.domain.repository.stock.StockPriceHistoryMapper;
import com.investment.portal.domain.repository.stock.StockRef;
import kwak.common.ai.AiGatewayClient;
import kwak.common.application.event.ActivityEvent;
import kwak.common.collector.CollectorGatewayClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MarketQuestionServiceTest {

    private static final String USER = "user-1";

    @Mock org.springframework.jdbc.core.JdbcTemplate db;
    @Mock CollectorGatewayClient collector;
    @Mock HoldingsNewsService holdingsNewsService;
    @Mock NewsService newsService;
    @Mock AiGatewayClient aiGatewayClient;
    @Mock StockResolver stockResolver;
    @Mock StockAliasMapper stockAliasMapper;
    @Mock StockPriceHistoryMapper stockPriceHistoryMapper;
    @Mock DividendHistoryMapper dividendHistoryMapper;
    @Mock MarketNewsLookupService marketNewsLookupService;
    @Mock ApplicationEventPublisher eventPublisher;
    @Mock com.investment.portal.domain.repository.calendar.MarketCalendarMapper calendarMapper;

    private MarketQuestionServiceImpl service;
    private com.investment.portal.application.service.calendar.MarketCalendarService calendar;

    @BeforeEach
    void setUp() {
        calendar = new com.investment.portal.application.service.calendar.MarketCalendarService(calendarMapper);
        // 의도추출 파서 / 기간해석은 실제 구현을 쓴다 — TradeCaptureServiceTest 와 같은 이유로,
        // LLM 응답 -> 질의 파라미터 변환까지가 이 기능의 본체라서 mock 으로 끊으면 안 된다.
        service = new MarketQuestionServiceImpl(
                aiGatewayClient, stockResolver, new StockAliasService(stockResolver, stockAliasMapper), new PeriodHintResolver(),
                new QuestionIntentParser(new ObjectMapper()),
                stockPriceHistoryMapper, dividendHistoryMapper, marketNewsLookupService, eventPublisher, newsService, holdingsNewsService, collector, db,
                new MarketCalendarAnswerer(calendar), calendar);
    }

    @Test
    void 오늘_미장은_포트폴리오_요약과_근거_두건만_반환한다() {
        var first = new MarketBriefingResponse.ArticleItem("기사1", "A", "https://example.org/1", null);
        var second = new MarketBriefingResponse.ArticleItem("기사2", "B", "javascript:alert(1)", null);
        var third = new MarketBriefingResponse.ArticleItem("기사3", "C", null, null);
        when(newsService.getMarketBriefing(KST_TODAY)).thenReturn(new MarketBriefingResponse(
                KST_TODAY, "나스닥 상승", "POSITIVE", List.of(first, first, second, third)));

        var res = service.ask(USER, new MarketQuestionRequest("오늘 미장어땠어?"));

        assertThat(res.questionType()).isEqualTo("MARKET_BRIEFING");
        assertThat(res.answer()).endsWith("나스닥 상승");
        assertThat(res.sources()).extracting(MarketQuestionResponse.Source::title).containsExactly("기사1", "기사2");
        assertThat(res.sources().get(1).url()).isNull();
        verifyNoInteractions(aiGatewayClient, stockResolver);
    }

    @Test
    void 어제_요약이_없으면_이전_발행일을_표시한다() {
        when(newsService.getMarketBriefing(KST_TODAY.minusDays(1))).thenReturn(new MarketBriefingResponse(
                LocalDate.of(2025, 2, 1), "이전 요약", null, List.of()));

        var res = service.ask(USER, new MarketQuestionRequest("어제 미장 어땠어?"));

        assertThat(res.answer()).contains("요약이 없어", "2025년 2월 1일", "이전 요약");
        verifyNoInteractions(aiGatewayClient, stockResolver);
    }

    @Test
    void 브리핑이_전혀_없으면_추측하지_않는다() {
        var res = service.ask(USER, new MarketQuestionRequest("미국 증시 오늘 요약해줘"));
        assertThat(res.answer()).contains("요약이 없어요");
        assertThat(res.sources()).isEmpty();
        verifyNoInteractions(aiGatewayClient);
    }

    @Test
    void 보유_종목_질문은_로그인_사용자와_포트폴리오로_조회한다() {
        var expected = new MarketQuestionResponse("HOLDINGS_NEWS", null, "종목별 뉴스", List.of());
        when(holdingsNewsService.answer(USER, 7L)).thenReturn(expected);
        var result = service.ask(USER, new MarketQuestionRequest("내가 가진 종목들 하루사이에 있었던 일 알려줘", null, 7L));
        assertThat(result).isEqualTo(expected);
        verifyNoInteractions(aiGatewayClient, stockResolver);
    }

    private MarketQuestionRequest ambiguous(String text) {
        return new MarketQuestionRequest(text, null, null, new MarketQuestionRequest.CommandContext(7L, null));
    }

    private void classify(String type, String stock, String period) {
        when(aiGatewayClient.chat(eq(QuestionIntentExtractionPrompt.COMMAND), anyString()))
                .thenReturn(new AiGatewayClient.ChatResponse("""
                        {"questionType":"%s","stockName":"%s","periodHint":"%s"}
                        """.formatted(type, stock, period), 0, 0));
    }

    @Test
    void 모호한_명령은_검색_분류_실제조회_등록_순으로_처리한다() {
        String text = "테슬라 올해 얼마나 벌었을까";
        when(collector.commandHints(USER, text)).thenReturn(java.util.Map.of("PERIOD_RETURN", "비슷한 표현"));
        classify("PERIOD_RETURN", "테슬라", "올해");
        when(stockResolver.resolve("테슬라", null))
                .thenReturn(new StockResolver.Resolution("TSLA", "테슬라", List.of()));
        when(stockPriceHistoryMapper.findClosestOnOrAfter(eq("TSLA"), any()))
                .thenReturn(Optional.of(priceRow("TSLA", LocalDate.of(2026, 1, 2), "200")));
        when(stockPriceHistoryMapper.findClosestOnOrBefore(eq("TSLA"), any()))
                .thenReturn(Optional.of(priceRow("TSLA", LocalDate.of(2026, 3, 11), "240")));
        var result = service.ask(USER, ambiguous(text));
        assertThat(result.answer()).contains("수익률", "20.00%");
        var order = org.mockito.Mockito.inOrder(collector, aiGatewayClient, stockPriceHistoryMapper);
        order.verify(collector).commandHints(USER, text);
        order.verify(aiGatewayClient).chat(eq(QuestionIntentExtractionPrompt.COMMAND),
                org.mockito.ArgumentMatchers.contains("비슷한 표현"));
        order.verify(stockPriceHistoryMapper).findClosestOnOrBefore(eq("TSLA"), any());
        order.verify(collector).rememberCommand(USER, text, "PERIOD_RETURN");
        org.mockito.Mockito.verifyNoMoreInteractions(aiGatewayClient);
    }

    @Test
    void 주식과_무관하면_검색_후_예시만_반환한다() {
        String text = "오늘 점심 뭐 먹을까";
        when(collector.commandHints(USER, text)).thenReturn(java.util.Map.of("DAY_NEWS", "오늘의 기사"));
        classify("UNKNOWN", null, null);
        var result = service.ask(USER, ambiguous(text));
        assertThat(result.answer()).contains("오늘 미장", "애플 어제");
        verify(collector).commandHints(USER, text);
        verify(collector, never()).rememberCommand(any(), any(), any());
        verifyNoInteractions(stockResolver, marketNewsLookupService, holdingsNewsService);
    }

    @Test
    void 조회결과가_없거나_재질문이면_등록하지_않는다() {
        stubApple();
        classify("DIVIDEND_SUMMARY", "애플", null);
        var result = service.ask(USER, ambiguous("애플이 나눠준 돈"));
        assertThat(result.answer()).contains("찾지 못했어요");
        classify("DAY_NEWS", "애플", null);
        assertThat(service.ask(USER, ambiguous("애플 그날 뭔데")).followUp()).isNotNull();
        verify(collector, never()).rememberCommand(any(), any(), any());
    }

    @Test
    void 벡터저장소_장애에도_시장_요약을_반환한다() {
        when(collector.commandHints(any(), any())).thenThrow(new RuntimeException());
        org.mockito.Mockito.doThrow(new RuntimeException()).when(collector).rememberCommand(any(), any(), any());
        classify("MARKET_BRIEFING", null, "오늘");
        when(newsService.getMarketBriefing(KST_TODAY)).thenReturn(
                new MarketBriefingResponse(KST_TODAY, "시장 요약", null, List.of()));
        assertThat(service.ask(USER, ambiguous("오늘 월가 분위기")).answer()).contains("시장 요약");
        verify(aiGatewayClient).chat(anyString(), anyString());
    }

    @Test
    void 검색_예시의_종목을_복사하면_선택된_다른_종목으로_대신_등록하지_않는다() {
        classify("PERIOD_RETURN", "애플", "올해");
        var request = new MarketQuestionRequest("테슬라 올해 얼마나 벌었을까", null, null,
                new MarketQuestionRequest.CommandContext(7L, "NVDA"));
        var result = service.ask(USER, request);
        assertThat(result.followUp().awaiting()).isEqualTo("STOCK");
        assertThat(result.followUp().stockName()).isNull();
        verifyNoInteractions(stockResolver);
        verify(collector, never()).rememberCommand(any(), any(), any());
    }

    // ── 질문 속 종목 우선 / 별칭 ─────────────────────────────────────────────────

    private static final StockResolver.Resolution NOT_FOUND = new StockResolver.Resolution(null, null, List.of());

    private MarketQuestionRequest withTeslaSelected(String text) {
        return new MarketQuestionRequest(text, null, null, new MarketQuestionRequest.CommandContext(7L, "TSLA"));
    }

    private void stubDayNews(String stockCd, String stockNm) {
        when(stockPriceHistoryMapper.findMaxChangeDay(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(marketNewsLookupService.findNewsForDate(eq(stockCd), eq(stockNm), any()))
                .thenReturn(List.of(MarketNewsRow.builder().title("news").build()));
        stubAnswer("어제 소식이에요.");
    }

    @Test
    void 선택한_종목보다_질문에_적은_종목으로_답한다() {
        classify("DAY_NEWS", "애플", "어제");
        stubApple();
        stubDayNews("AAPL", "애플");

        var res = service.ask(USER, withTeslaSelected("애플 어제 왜 떨어졌어?"));

        assertThat(res.stockNm()).isEqualTo("애플");
        verify(stockResolver, never()).resolve("TSLA", null);
    }

    @Test
    void 질문에_종목이_없으면_선택한_종목으로_답한다() {
        classify("DAY_NEWS", "null", "어제");
        when(stockResolver.resolve("TSLA", null)).thenReturn(new StockResolver.Resolution("TSLA", "테슬라", List.of()));
        stubDayNews("TSLA", "테슬라");

        assertThat(service.ask(USER, withTeslaSelected("어제 왜 떨어졌어?")).stockNm()).isEqualTo("테슬라");
    }

    @Test
    void 모르는_표현은_확인을_받고_맞다고_하면_저장한_뒤_이어서_답한다() {
        stubIntent("DAY_NEWS", "애플사는", "어제");
        when(stockResolver.resolve("애플사는", null)).thenReturn(NOT_FOUND);
        when(stockResolver.resolve("애플사", null)).thenReturn(NOT_FOUND);
        when(stockResolver.resolve(null, "AAPL")).thenReturn(new StockResolver.Resolution("AAPL", "애플", List.of()));
        when(aiGatewayClient.chat(QuestionIntentExtractionPrompt.STOCK_GUESS, "애플사는"))
                .thenReturn(new AiGatewayClient.ChatResponse("{\"stockName\":\"AAPL\"}", 0, 0));

        var asked = service.ask(USER, new MarketQuestionRequest("애플사는 어제 왜 떨어졌어?"));

        assertThat(asked.answer()).contains("애플사", "애플 (AAPL)");
        assertThat(asked.followUp()).isEqualTo(
                new MarketQuestionFollowUp("STOCK_CONFIRM", "DAY_NEWS", "애플사", "어제", "AAPL"));
        verify(stockAliasMapper, never()).upsert(any(), any(), any(), any());

        when(stockResolver.resolve("AAPL", null)).thenReturn(new StockResolver.Resolution("AAPL", "애플", List.of()));
        stubDayNews("AAPL", "애플");
        var answered = service.ask(USER, new MarketQuestionRequest("네, 맞아요", asked.followUp()));

        assertThat(answered.stockNm()).isEqualTo("애플");
        assertThat(answered.followUp()).isNull();
        verify(stockAliasMapper).upsert(USER, "애플사", "AAPL", "USER");
    }

    @Test
    void 아니라고_하면_저장하지_않고_종목을_다시_묻는다() {
        var res = service.ask(USER, new MarketQuestionRequest("아니요",
                new MarketQuestionFollowUp("STOCK_CONFIRM", "DAY_NEWS", "애플사", "어제", "AAPL")));

        assertThat(res.followUp()).isEqualTo(new MarketQuestionFollowUp("STOCK", "DAY_NEWS", null, "어제"));
        verifyNoInteractions(stockAliasMapper, aiGatewayClient);
    }

    @Test
    void 저장된_별칭은_조사가_붙어도_확인_없이_연결한다() {
        stubIntent("DAY_NEWS", "애플사는", "어제");
        when(stockResolver.resolve("애플사는", null)).thenReturn(NOT_FOUND);
        when(stockResolver.resolve("애플사", null)).thenReturn(NOT_FOUND);
        when(stockResolver.resolve(null, "AAPL")).thenReturn(new StockResolver.Resolution("AAPL", "애플", List.of()));
        when(stockAliasMapper.findStockCd(USER, "애플사")).thenReturn(Optional.of("AAPL"));
        stubDayNews("AAPL", "애플");

        assertThat(service.ask(USER, new MarketQuestionRequest("애플사는 어제 왜 떨어졌어?")).stockNm()).isEqualTo("애플");
        verify(aiGatewayClient, never()).chat(eq(QuestionIntentExtractionPrompt.STOCK_GUESS), anyString());
    }

    @Test
    void 별칭_테이블이_없어도_종목을_되묻는_기존_동작은_유지한다() {
        stubIntent("DAY_NEWS", "애플사", "어제");
        when(stockResolver.resolve("애플사", null)).thenReturn(NOT_FOUND);
        when(stockAliasMapper.findStockCd(any(), any()))
                .thenThrow(new org.springframework.dao.InvalidDataAccessResourceUsageException("no table"));

        assertThat(service.ask(USER, new MarketQuestionRequest("애플사 어제 왜 떨어졌어?")).followUp().awaiting())
                .isEqualTo("STOCK");
    }

    private void stubIntent(String questionType, String stockName, String periodHint) {
        when(aiGatewayClient.chat(eq(QuestionIntentExtractionPrompt.SYSTEM), anyString()))
                .thenReturn(new AiGatewayClient.ChatResponse(
                        """
                        {"questionType":"%s","stockName":%s,"periodHint":%s}
                        """.formatted(
                                questionType,
                                stockName == null ? "null" : "\"" + stockName + "\"",
                                periodHint == null ? "null" : "\"" + periodHint + "\""),
                        0, 0));
    }

    private void stubAnswer(String answer) {
        when(aiGatewayClient.chat(eq(MarketAnswerPrompt.SYSTEM), anyString()))
                .thenReturn(new AiGatewayClient.ChatResponse(answer, 0, 0));
    }

    // ── happy path ───────────────────────────────────────────────────────────────

    @Test
    void MAX_DROP_DAY_정상_흐름() {
        stubIntent("MAX_DROP_DAY", "애플", "올해");
        stubAnswer("2026년 3월 11일, 애플은 공급망 경고로 5% 하락했습니다.");
        when(stockResolver.resolve("애플", null))
                .thenReturn(new StockResolver.Resolution("AAPL", "애플", List.of()));
        StockPriceMoveRow moveRow = StockPriceMoveRow.builder()
                .priceDt(LocalDate.of(2026, 3, 11))
                .prevClose(new BigDecimal("250.00"))
                .closePrice(new BigDecimal("237.50"))
                .changePct(new BigDecimal("-5.0000"))
                .build();
        when(stockPriceHistoryMapper.findMaxChangeDay(eq("AAPL"), any(), any(), eq("DROP")))
                .thenReturn(Optional.of(moveRow));
        when(marketNewsLookupService.findNewsForDate(eq("AAPL"), eq("애플"), eq(LocalDate.of(2026, 3, 11))))
                .thenReturn(List.of(MarketNewsRow.builder().title("Apple 급락").source("Reuters").build()));

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("올해 애플 가장 많이 하락했던 날 무슨 일이 있었는지"));

        assertThat(res.questionType()).isEqualTo("MAX_DROP_DAY");
        assertThat(res.stockNm()).isEqualTo("애플");
        assertThat(res.answer()).contains("하락");
        verify(marketNewsLookupService).findNewsForDate("AAPL", "애플", LocalDate.of(2026, 3, 11));
    }

    @Test
    void MAX_GAIN_DAY_정상_흐름은_GAIN_방향으로_쿼리한다() {
        stubIntent("MAX_GAIN_DAY", "삼성전자", "최근 3개월");
        stubAnswer("최근 3개월 중 3월 5일에 가장 많이 올랐습니다.");
        when(stockResolver.resolve("삼성전자", null))
                .thenReturn(new StockResolver.Resolution("005930.KS", "삼성전자", List.of()));
        when(stockPriceHistoryMapper.findMaxChangeDay(eq("005930.KS"), any(), any(), eq("GAIN")))
                .thenReturn(Optional.of(StockPriceMoveRow.builder()
                        .priceDt(LocalDate.of(2026, 3, 5))
                        .prevClose(new BigDecimal("70000"))
                        .closePrice(new BigDecimal("75000"))
                        .changePct(new BigDecimal("7.14"))
                        .build()));
        when(marketNewsLookupService.findNewsForDate(any(), any(), any())).thenReturn(List.of());

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("삼성전자 최근 3개월 중 제일 오른 날"));

        assertThat(res.questionType()).isEqualTo("MAX_GAIN_DAY");
        verify(stockPriceHistoryMapper).findMaxChangeDay(eq("005930.KS"), any(), any(), eq("GAIN"));
    }

    @Test
    void PERIOD_RETURN_정상_흐름() {
        stubIntent("PERIOD_RETURN", "테슬라", "올해");
        stubAnswer("테슬라는 올해 20% 상승했습니다.");
        when(stockResolver.resolve("테슬라", null))
                .thenReturn(new StockResolver.Resolution("TSLA", "테슬라", List.of()));
        when(stockPriceHistoryMapper.findClosestOnOrAfter(eq("TSLA"), any()))
                .thenReturn(Optional.of(priceRow("TSLA", LocalDate.of(2026, 1, 2), "200")));
        when(stockPriceHistoryMapper.findClosestOnOrBefore(eq("TSLA"), any()))
                .thenReturn(Optional.of(priceRow("TSLA", LocalDate.of(2026, 3, 11), "240")));

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("테슬라 올해 수익률 얼마야?"));

        assertThat(res.questionType()).isEqualTo("PERIOD_RETURN");
        // 뉴스 조회는 가격 변동일이 아닌 질문 유형이라 호출되지 않는다
        verifyNoInteractions(marketNewsLookupService);
    }

    @Test
    void PERIOD_HIGH_LOW_정상_흐름() {
        stubIntent("PERIOD_HIGH_LOW", "엔비디아", "올해");
        stubAnswer("엔비디아는 올해 1월에 최고가를 기록했습니다.");
        when(stockResolver.resolve("엔비디아", null))
                .thenReturn(new StockResolver.Resolution("NVDA", "엔비디아", List.of()));
        when(stockPriceHistoryMapper.findPeriodHighDay(eq("NVDA"), any(), any()))
                .thenReturn(Optional.of(priceRow("NVDA", LocalDate.of(2026, 1, 15), "150")));
        when(stockPriceHistoryMapper.findPeriodLowDay(eq("NVDA"), any(), any()))
                .thenReturn(Optional.of(priceRow("NVDA", LocalDate.of(2026, 2, 1), "110")));

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("엔비디아 올해 최고가 최저가"));

        assertThat(res.questionType()).isEqualTo("PERIOD_HIGH_LOW");
    }

    @Test
    void DIVIDEND_SUMMARY_정상_흐름은_기존_DividendHistoryMapper를_그대로_쓴다() {
        stubIntent("DIVIDEND_SUMMARY", "코카콜라", null);
        stubAnswer("코카콜라는 분기마다 0.48달러씩 배당했습니다.");
        when(stockResolver.resolve("코카콜라", null))
                .thenReturn(new StockResolver.Resolution("KO", "코카콜라", List.of()));
        when(dividendHistoryMapper.findRecentByStockCd(eq("KO"), anyInt()))
                .thenReturn(List.of(DividendHistory.builder()
                        .stockCd("KO").exDate(LocalDate.of(2026, 2, 1)).dividend(new BigDecimal("0.48"))
                        .build()));

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("코카콜라 최근 배당 얼마씩 줬어"));

        assertThat(res.questionType()).isEqualTo("DIVIDEND_SUMMARY");
        verify(dividendHistoryMapper).findRecentByStockCd("KO", 8);
        verifyNoInteractions(stockPriceHistoryMapper);
    }

    // ── 실패 지점 ────────────────────────────────────────────────────────────────

    @Test
    void 질문유형이_UNKNOWN이면_아무것도_조회하지_않고_안내문구로_끝난다() {
        stubIntent("UNKNOWN", null, null);

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("오늘 날씨 어때"));

        assertThat(res.questionType()).isEqualTo("UNKNOWN");
        assertThat(res.answer()).contains("주식과 투자", "오늘 미장 어땠어?");
        verifyNoInteractions(stockResolver, stockPriceHistoryMapper, dividendHistoryMapper, marketNewsLookupService);
    }

    @Test
    void 종목을_전혀_못_찾으면_후보_없이_안내한다() {
        stubIntent("MAX_DROP_DAY", "듣보잡종목", "올해");
        when(stockResolver.resolve("듣보잡종목", null))
                .thenReturn(new StockResolver.Resolution(null, null, List.of()));

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("듣보잡종목 올해 가장 하락한 날"));

        assertThat(res.answer()).contains("찾지 못했어요");
        verifyNoInteractions(stockPriceHistoryMapper, marketNewsLookupService);
    }

    @Test
    void 동명이의_종목은_후보를_나열한다() {
        stubIntent("MAX_DROP_DAY", "삼성", "올해");
        when(stockResolver.resolve("삼성", null)).thenReturn(new StockResolver.Resolution(
                null, null, List.of(new StockRef("005930.KS", "삼성전자"), new StockRef("006400.KS", "삼성SDI"))));

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("삼성 올해 가장 하락한 날"));

        assertThat(res.answer()).contains("삼성전자").contains("삼성SDI");
        verifyNoInteractions(stockPriceHistoryMapper);
    }

    @Test
    void 기간_내_가격_이력이_없으면_안내하고_뉴스는_조회하지_않는다() {
        stubIntent("MAX_DROP_DAY", "애플", "올해");
        when(stockResolver.resolve("애플", null))
                .thenReturn(new StockResolver.Resolution("AAPL", "애플", List.of()));
        when(stockPriceHistoryMapper.findMaxChangeDay(eq("AAPL"), any(), any(), eq("DROP")))
                .thenReturn(Optional.empty());

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("올해 애플 가장 하락한 날"));

        assertThat(res.answer()).contains("찾지 못했어요");
        verifyNoInteractions(marketNewsLookupService);
    }

    @Test
    void 뉴스를_못_찾아도_가격_사실_답변은_정상_생성된다() {
        stubIntent("MAX_DROP_DAY", "애플", "올해");
        stubAnswer("2026년 3월 11일 애플은 5% 하락했습니다. 관련 뉴스는 찾지 못했습니다.");
        when(stockResolver.resolve("애플", null))
                .thenReturn(new StockResolver.Resolution("AAPL", "애플", List.of()));
        when(stockPriceHistoryMapper.findMaxChangeDay(eq("AAPL"), any(), any(), eq("DROP")))
                .thenReturn(Optional.of(StockPriceMoveRow.builder()
                        .priceDt(LocalDate.of(2026, 3, 11))
                        .prevClose(new BigDecimal("250")).closePrice(new BigDecimal("237.5"))
                        .changePct(new BigDecimal("-5.0")).build()));
        when(marketNewsLookupService.findNewsForDate(any(), any(), any())).thenReturn(List.of());

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("올해 애플 가장 하락한 날"));

        assertThat(res.answer()).contains("찾지 못했습니다");
    }

    @Test
    void 의도추출_LLM_호출이_실패하면_서비스이용불가_예외() {
        when(aiGatewayClient.chat(eq(QuestionIntentExtractionPrompt.SYSTEM), anyString()))
                .thenThrow(new RuntimeException("connection refused"));

        assertThatThrownBy(() -> service.ask(USER, new MarketQuestionRequest("올해 애플 가장 하락한 날")))
                .isInstanceOf(MarketQuestionUnavailableException.class);
    }

    @Test
    void 서술_LLM_호출이_실패하면_서비스이용불가_예외() {
        stubIntent("MAX_DROP_DAY", "애플", "올해");
        when(stockResolver.resolve("애플", null))
                .thenReturn(new StockResolver.Resolution("AAPL", "애플", List.of()));
        when(stockPriceHistoryMapper.findMaxChangeDay(eq("AAPL"), any(), any(), eq("DROP")))
                .thenReturn(Optional.of(StockPriceMoveRow.builder()
                        .priceDt(LocalDate.of(2026, 3, 11))
                        .prevClose(new BigDecimal("250")).closePrice(new BigDecimal("237.5"))
                        .changePct(new BigDecimal("-5.0")).build()));
        when(marketNewsLookupService.findNewsForDate(any(), any(), any())).thenReturn(List.of());
        when(aiGatewayClient.chat(eq(MarketAnswerPrompt.SYSTEM), anyString()))
                .thenThrow(new RuntimeException("ai down"));

        assertThatThrownBy(() -> service.ask(USER, new MarketQuestionRequest("올해 애플 가장 하락한 날")))
                .isInstanceOf(MarketQuestionUnavailableException.class);
    }

    // ── 프롬프트 활동로그 ────────────────────────────────────────────────────────

    private ActivityEvent publishedEvent() {
        ArgumentCaptor<ActivityEvent> captor = ArgumentCaptor.forClass(ActivityEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());
        return captor.getValue();
    }

    @Test
    void 질문_원문과_판정된_질문유형이_활동로그로_남는다() {
        stubIntent("DIVIDEND_SUMMARY", "코카콜라", "최근");
        when(stockResolver.resolve("코카콜라", null))
                .thenReturn(new StockResolver.Resolution("KO", "코카콜라", List.of()));
        when(dividendHistoryMapper.findRecentByStockCd("KO", 8)).thenReturn(List.of());

        service.ask(USER, new MarketQuestionRequest("코카콜라 최근 배당 얼마씩 줬어"));

        ActivityEvent event = publishedEvent();
        assertThat(event.userId()).isEqualTo(USER);
        assertThat(event.actionType()).isEqualTo("AI_QA_ASK");
        assertThat(event.targetType()).isEqualTo("QUESTION_TYPE");
        assertThat(event.targetId()).isEqualTo("DIVIDEND_SUMMARY");
        assertThat(event.detail()).isEqualTo("코카콜라 최근 배당 얼마씩 줬어");
    }

    @Test
    void 이해하지_못한_질문도_UNKNOWN으로_활동로그에_남는다() {
        stubIntent("UNKNOWN", null, null);

        service.ask(USER, new MarketQuestionRequest("오늘 날씨 어때"));

        ActivityEvent event = publishedEvent();
        assertThat(event.targetId()).isEqualTo("UNKNOWN");
        assertThat(event.detail()).isEqualTo("오늘 날씨 어때");
    }

    @Test
    void AI_장애로_실패한_질문도_FAILED로_활동로그에_남는다() {
        when(aiGatewayClient.chat(eq(QuestionIntentExtractionPrompt.SYSTEM), anyString()))
                .thenThrow(new RuntimeException("connection refused"));

        assertThatThrownBy(() -> service.ask(USER, new MarketQuestionRequest("올해 애플 가장 하락한 날")))
                .isInstanceOf(MarketQuestionUnavailableException.class);

        ActivityEvent event = publishedEvent();
        assertThat(event.targetId()).isEqualTo("FAILED");
        assertThat(event.detail()).isEqualTo("올해 애플 가장 하락한 날");
    }

    // ── DAY_NEWS ─────────────────────────────────────────────────────────────────

    private static final LocalDate KST_TODAY = LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));

    @Test
    void 어제_종목_뉴스는_저장된_요약을_AI_호출_없이_반환한다() {
        stubApple();
        when(marketNewsLookupService.findDailySummary("AAPL", KST_TODAY.minusDays(1)))
                .thenReturn(List.of(MarketNewsRow.builder().content("저장된 요약").title("기사")
                        .url("https://example.com/apple").build()));
        for (String question : List.of("어제 애플 뉴스", "애플 어제 뉴스 알려줘", "어제애플뉴스요약해줘")) {
            var result = service.ask(USER, new MarketQuestionRequest(question));
            assertThat(result.answer()).endsWith("저장된 요약");
            assertThat(result.sources()).extracting(MarketQuestionResponse.Source::title).containsExactly("기사");
        }
        verifyNoInteractions(aiGatewayClient, stockPriceHistoryMapper);
        verify(marketNewsLookupService, never()).findNewsForDate(any(), any(), any());
    }

    @Test
    void 미리_생성하지_않은_종목은_서술_AI만_한번_호출한다() {
        stubApple();
        stubAnswer("새 요약");
        when(marketNewsLookupService.findNewsForDate("AAPL", "애플", KST_TODAY))
                .thenReturn(List.of(MarketNewsRow.builder().title("새 기사").build()));
        var result = service.ask(USER, new MarketQuestionRequest("오늘 애플 뉴스 알려줘"));
        assertThat(result.answer()).isEqualTo("새 요약");
        verify(aiGatewayClient).chat(eq(MarketAnswerPrompt.SYSTEM), anyString());
        org.mockito.Mockito.verifyNoMoreInteractions(aiGatewayClient);
    }

    @Test
    void 구글과_규글은_알파벳_C주로_바로_조회한다() {
        when(stockResolver.resolve("GOOG", null))
                .thenReturn(new StockResolver.Resolution("GOOG", "알파벳", List.of()));
        when(marketNewsLookupService.findDailySummary("GOOG", KST_TODAY.minusDays(1)))
                .thenReturn(List.of(MarketNewsRow.builder().content("C주 요약").title("기사").build()));
        for (String q : List.of("어제 규글 어땠어?", "구글은 어제 어땠어?", "어제구글뉴스", "어제 Google 어때?", "어제 알파벳 C주 뉴스")) {
            var result = service.ask(USER, new MarketQuestionRequest(q));
            assertThat(result.answer()).as(q).contains("알파벳 C (GOOG)", "C주 요약");
        }
        verifyNoInteractions(aiGatewayClient, stockPriceHistoryMapper);
    }

    @Test
    void 명시한_A주는_그대로_조회한다() {
        when(stockResolver.resolve("GOOGL", null))
                .thenReturn(new StockResolver.Resolution("GOOGL", "알파벳", List.of()));
        when(marketNewsLookupService.findDailySummary("GOOGL", KST_TODAY.minusDays(1)))
                .thenReturn(List.of(MarketNewsRow.builder().content("A주 요약").title("기사").build()));
        for (String q : List.of("어제 구글 A주 어땠어?", "GOOGL 어제 뉴스", "어제 알파벳 A 뉴스")) {
            assertThat(service.ask(USER, new MarketQuestionRequest(q)).answer()).as(q)
                    .contains("알파벳 A (GOOGL)", "A주 요약");
        }
        verifyNoInteractions(aiGatewayClient);
    }

    @Test
    void 구글만_입력하면_C주_최근_소식을_검색한다() {
        when(stockResolver.resolve("GOOG", null))
                .thenReturn(new StockResolver.Resolution("GOOG", "Alphabet Inc. Class C", List.of()));
        var result = service.ask(USER, new MarketQuestionRequest("구글"));
        assertThat(result.questionType()).isEqualTo("STOCK_NEWS");
        verify(marketNewsLookupService).searchStockNews(eq("GOOG"), anyString(), eq(KST_TODAY.minusDays(6)), eq(KST_TODAY));
        verifyNoInteractions(aiGatewayClient);
    }

    private void stubApple() {
        when(stockResolver.resolve("애플", null))
                .thenReturn(new StockResolver.Resolution("AAPL", "애플", List.of()));
    }

    @Test
    void DAY_NEWS는_그날_등락_기사_공시를_사실로_넘기고_근거를_돌려준다() {
        LocalDate yesterday = KST_TODAY.minusDays(1);
        stubIntent("DAY_NEWS", "애플", "어제");
        stubAnswer("어제 애플은 실적을 발표했고 주가는 2% 올랐어요.");
        stubApple();
        when(stockPriceHistoryMapper.findMaxChangeDay("AAPL", yesterday, yesterday, "DROP"))
                .thenReturn(Optional.of(StockPriceMoveRow.builder()
                        .priceDt(yesterday)
                        .prevClose(new BigDecimal("250.00")).closePrice(new BigDecimal("255.00"))
                        .changePct(new BigDecimal("2.0000")).build()));
        when(marketNewsLookupService.findNewsForDate("AAPL", "애플", yesterday))
                .thenReturn(List.of(MarketNewsRow.builder()
                        .title("Apple beats estimates").source("Reuters")
                        .content("x".repeat(2000))
                        .url("https://finnhub.io/api/news?id=1")
                        .publishedAt(LocalDateTime.of(2026, 12, 18, 6, 30)).build()));
        when(marketNewsLookupService.findFilingsForDate("AAPL", yesterday))
                .thenReturn(List.of(SecFilingRow.builder()
                        .form("8-K").items("2.02,9.01").eventType("EARNINGS")
                        .filedDate(yesterday).docUrl("javascript:alert(1)").build()));

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("애플 어제 무슨 일 있었어?"));

        assertThat(res.questionType()).isEqualTo("DAY_NEWS");
        assertThat(res.answer()).contains("실적");

        ArgumentCaptor<String> userMessage = ArgumentCaptor.forClass(String.class);
        verify(aiGatewayClient).chat(eq(MarketAnswerPrompt.SYSTEM), userMessage.capture());
        assertThat(userMessage.getValue())
                .contains("등락 방향: 상승")
                .contains("NEWS:\n1. Apple beats estimates (Reuters)")
                .contains("FILINGS:\n1. 8-K")
                .contains("실적 발표, 재무제표·첨부 문서")
                .doesNotContain("x".repeat(MarketQuestionServiceImpl.NEWS_CONTENT_MAX_CHARS + 1));

        assertThat(res.sources()).hasSize(2);
        assertThat(res.sources().get(0).kind()).isEqualTo("NEWS");
        assertThat(res.sources().get(0).url()).isEqualTo("https://finnhub.io/api/news?id=1");
        assertThat(res.sources().get(0).publishedAt()).isEqualTo("2026-12-18 06:30");
        assertThat(res.sources().get(1).kind()).isEqualTo("FILING");
        assertThat(res.sources().get(1).title()).isEqualTo("8-K · 실적 발표, 재무제표·첨부 문서");
        assertThat(res.sources().get(1).url()).as("http(s) 가 아닌 주소는 내보내지 않는다").isNull();
    }

    @Test
    void DAY_NEWS에서_그날_시세가_없어도_기사가_있으면_답한다() {
        LocalDate yesterday = KST_TODAY.minusDays(1);
        stubIntent("DAY_NEWS", "애플", "어제");
        stubAnswer("이날은 거래가 없었지만 이런 소식이 있었어요.");
        stubApple();
        when(stockPriceHistoryMapper.findMaxChangeDay(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(marketNewsLookupService.findNewsForDate("AAPL", "애플", yesterday))
                .thenReturn(List.of(MarketNewsRow.builder().title("Apple news").build()));
        when(marketNewsLookupService.findFilingsForDate(any(), any())).thenReturn(List.of());

        service.ask(USER, new MarketQuestionRequest("애플 어제 무슨 일 있었어?"));

        ArgumentCaptor<String> userMessage = ArgumentCaptor.forClass(String.class);
        verify(aiGatewayClient).chat(eq(MarketAnswerPrompt.SYSTEM), userMessage.capture());
        assertThat(userMessage.getValue()).containsAnyOf("이날 거래 기록이 없습니다", "주말이라").doesNotContain("FILINGS:");
    }

    @Test
    void DAY_NEWS에서_시세_기사_공시가_모두_없으면_서술_LLM을_부르지_않는다() {
        stubIntent("DAY_NEWS", "애플", "어제");
        stubApple();
        when(stockPriceHistoryMapper.findMaxChangeDay(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(marketNewsLookupService.findNewsForDate(any(), any(), any())).thenReturn(List.of());
        when(marketNewsLookupService.findFilingsForDate(any(), any())).thenReturn(List.of());

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("애플 어제 무슨 일 있었어?"));

        assertThat(res.answer()).contains("소식을 찾지 못했어요");
        assertThat(res.sources()).isEmpty();
        verify(aiGatewayClient, never()).chat(eq(MarketAnswerPrompt.SYSTEM), anyString());
    }

    @Test
    void DAY_NEWS에서_날짜를_모르면_아무것도_조회하지_않고_날짜를_묻는다() {
        stubIntent("DAY_NEWS", "애플", "그날");
        stubApple();

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("애플 그날 무슨 일 있었어?"));

        assertThat(res.questionType()).isEqualTo("DAY_NEWS");
        assertThat(res.answer()).contains("어느 날의 소식인지");
        verifyNoInteractions(stockPriceHistoryMapper, marketNewsLookupService);
    }

    @Test
    void 최대_하락일_답변도_그날_기사를_근거로_돌려준다() {
        stubIntent("MAX_DROP_DAY", "애플", "올해");
        stubAnswer("하락했습니다.");
        stubApple();
        when(stockPriceHistoryMapper.findMaxChangeDay(eq("AAPL"), any(), any(), eq("DROP")))
                .thenReturn(Optional.of(StockPriceMoveRow.builder()
                        .priceDt(LocalDate.of(2026, 3, 11))
                        .prevClose(new BigDecimal("250")).closePrice(new BigDecimal("240"))
                        .changePct(new BigDecimal("-4")).build()));
        when(marketNewsLookupService.findNewsForDate(any(), any(), any()))
                .thenReturn(List.of(MarketNewsRow.builder().title("Apple falls").source("CNBC")
                        .url("https://cnbc.com/a").build()));
        when(marketNewsLookupService.findFilingsForDate("AAPL", LocalDate.of(2026, 3, 11)))
                .thenReturn(List.of(SecFilingRow.builder().form("8-K").items("2.02").eventType("EARNINGS")
                        .filedDate(LocalDate.of(2026, 3, 11)).docUrl("https://sec.gov/a").build()));

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("올해 애플 가장 많이 하락한 날"));

        assertThat(res.sources()).extracting(MarketQuestionResponse.Source::kind).containsExactly("NEWS", "FILING");
        assertThat(res.sources().get(0).title()).isEqualTo("Apple falls");
        ArgumentCaptor<String> userMessage = ArgumentCaptor.forClass(String.class);
        verify(aiGatewayClient).chat(eq(MarketAnswerPrompt.SYSTEM), userMessage.capture());
        assertThat(userMessage.getValue()).contains("FILINGS:").contains("2026년 3월 11일 접수");
    }

    // ── 최근 소식(STOCK_NEWS) ────────────────────────────────────────────────────

    private static CollectorGatewayClient.SearchHit newsHit(String title, String publishedAt) {
        return new CollectorGatewayClient.SearchHit("NEWS", 1L, title, title + " 요약", "Reuters",
                "https://reuters.com/" + title.length(), publishedAt, List.of("AAPL"), null, null, 0.8);
    }

    @Test
    void 최근_소식은_검색한_기사와_공시를_기간과_함께_넘긴다() {
        stubIntent("STOCK_NEWS", "애플", "요즘");
        stubAnswer("요즘 애플은 신제품과 실적 소식이 있었어요.");
        stubApple();
        CollectorGatewayClient.SearchHit filing = new CollectorGatewayClient.SearchHit("FILING", 9L,
                "Apple Inc. 8-K: 실적 발표", null, "SEC", "https://sec.gov/f", "2026-12-17",
                List.of("AAPL"), "EARNINGS", "8-K", 0.7);
        when(marketNewsLookupService.searchStockNews(eq("AAPL"), anyString(), any(), any()))
                .thenReturn(List.of(newsHit("Apple unveils", "2026-12-18T06:30:00+09:00"), filing));

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("애플 요즘 무슨 일 있어?"));

        assertThat(res.questionType()).isEqualTo("STOCK_NEWS");
        assertThat(res.answer()).contains("신제품");
        assertThat(res.sources()).extracting(MarketQuestionResponse.Source::kind).containsExactly("NEWS", "FILING");
        assertThat(res.sources()).extracting(MarketQuestionResponse.Source::publishedAt)
                .containsExactly("2026-12-18 06:30", "2026-12-17");
        ArgumentCaptor<String> userMessage = ArgumentCaptor.forClass(String.class);
        verify(aiGatewayClient).chat(eq(MarketAnswerPrompt.SYSTEM), userMessage.capture());
        java.time.format.DateTimeFormatter fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy년 M월 d일");
        String period = KST_TODAY.minusDays(6).format(fmt) + " ~ " + KST_TODAY.format(fmt);
        assertThat(userMessage.getValue())
                .contains("- 기간: " + period)
                .contains("NEWS:\n1. Apple unveils (Reuters, 2026-12-18 06:30)")
                .contains("FILINGS:\n1. Apple Inc. 8-K: 실적 발표 (SEC, 2026-12-17)");
        verify(marketNewsLookupService).searchStockNews("AAPL", "애플 요즘 무슨 일 있어?",
                KST_TODAY.minusDays(6), KST_TODAY);
        verify(marketNewsLookupService, never()).findNewsForDate(any(), any(), any());
    }

    @Test
    void 질문에_종목명이_없으면_검색어_앞에_붙인다() {
        stubIntent("STOCK_NEWS", "애플", null);
        stubAnswer("답변");
        stubApple();
        when(marketNewsLookupService.searchStockNews(any(), anyString(), any(), any()))
                .thenReturn(List.of(newsHit("Apple unveils", "2026-12-18T06:30:00+09:00")));

        service.ask(USER, new MarketQuestionRequest("AAPL 요즘 왜 이렇게 떨어져?"));

        verify(marketNewsLookupService).searchStockNews(eq("AAPL"), eq("애플 AAPL 요즘 왜 이렇게 떨어져?"), any(), any());
    }

    @Test
    void 종목_최근_뉴스는_의도추출_없이_일주일_전체에서_찾는다() {
        stubApple();
        stubAnswer("애플 소식입니다.");
        when(marketNewsLookupService.recentArticles("AAPL", KST_TODAY.minusDays(6), KST_TODAY))
                .thenReturn(List.of(MarketNewsRow.builder().title("Apple news").source("CNBC").build()));

        var res = service.ask(USER, new MarketQuestionRequest("애플 최근 뉴스 알려줘"));

        assertThat(res.sources()).extracting(MarketQuestionResponse.Source::title).containsExactly("Apple news");
        verify(marketNewsLookupService, never()).findNewsForDate(any(), any(), any());
    }

    @Test
    void 최근_소식_검색이_비면_기간_마지막_날_기사로_대신한다() {
        stubIntent("STOCK_NEWS", "애플", "이번 주");
        stubAnswer("오늘 애플은 이런 소식이 있었어요.");
        stubApple();
        when(marketNewsLookupService.searchStockNews(any(), any(), any(), any())).thenReturn(List.of());
        when(marketNewsLookupService.findNewsForDate("AAPL", "애플", KST_TODAY))
                .thenReturn(List.of(MarketNewsRow.builder().title("Apple today").source("CNBC").build()));
        when(marketNewsLookupService.findFilingsForDate(any(), any())).thenReturn(List.of());

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("애플 이번 주 소식"));

        assertThat(res.questionType()).isEqualTo("STOCK_NEWS");
        assertThat(res.sources()).extracting(MarketQuestionResponse.Source::title).containsExactly("Apple today");
        ArgumentCaptor<String> userMessage = ArgumentCaptor.forClass(String.class);
        verify(aiGatewayClient).chat(eq(MarketAnswerPrompt.SYSTEM), userMessage.capture());
        assertThat(userMessage.getValue()).contains("기간 전체에서는 찾지 못해");
    }

    @Test
    void 최근_소식이_하나도_없으면_서술_LLM을_부르지_않는다() {
        stubIntent("STOCK_NEWS", "애플", "요즘");
        stubApple();
        when(marketNewsLookupService.searchStockNews(any(), any(), any(), any())).thenReturn(List.of());
        when(marketNewsLookupService.findNewsForDate(any(), any(), any())).thenReturn(List.of());
        when(marketNewsLookupService.findFilingsForDate(any(), any())).thenReturn(List.of());

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("애플 요즘 무슨 일 있어?"));

        assertThat(res.questionType()).isEqualTo("STOCK_NEWS");
        assertThat(res.answer()).contains("소식을 찾지 못했어요");
        assertThat(res.sources()).isEmpty();
        verify(aiGatewayClient, never()).chat(eq(MarketAnswerPrompt.SYSTEM), anyString());
    }

    @Test
    void 하루_소식으로_분류됐어도_요즘이면_되묻지_않고_최근_소식으로_답한다() {
        stubIntent("DAY_NEWS", "애플", "요즘");
        stubAnswer("요즘 애플은...");
        stubApple();
        when(marketNewsLookupService.searchStockNews(any(), any(), any(), any()))
                .thenReturn(List.of(newsHit("Apple unveils", "2026-12-18T06:30:00+09:00")));

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("애플 요즘 무슨 일 있어?"));

        assertThat(res.questionType()).isEqualTo("STOCK_NEWS");
        assertThat(res.followUp()).isNull();
        verifyNoInteractions(stockPriceHistoryMapper);
    }

    @Test
    void 출처_시각은_KST_로_보여주고_날짜만_있으면_그대로_둔다() {
        assertThat(MarketQuestionServiceImpl.displayTime("2026-12-17T21:30:00Z")).isEqualTo("2026-12-18 06:30");
        assertThat(MarketQuestionServiceImpl.displayTime("2026-12-18T06:30:00+09:00")).isEqualTo("2026-12-18 06:30");
        assertThat(MarketQuestionServiceImpl.displayTime("2026-12-17")).isEqualTo("2026-12-17");
        assertThat(MarketQuestionServiceImpl.displayTime(null)).isNull();
    }

    @Test
    void 이해하지_못한_질문의_안내에_날짜_소식_예시가_있다() {
        stubIntent("UNKNOWN", null, null);

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("오늘 날씨 어때"));

        assertThat(res.answer()).contains("어제 무슨 일 있었어");
        assertThat(res.answer()).contains("요즘 무슨 일 있어");
        assertThat(res.sources()).isEmpty();
    }

    // ── 되묻기 이어받기(followUp) ──────────────────────────────────────────────────

    @Test
    void 날짜를_되물을_때_앞_질문의_의도를_followUp_에_싣는다() {
        stubIntent("DAY_NEWS", "애플", "그날");
        stubApple();

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("애플 그날 무슨 일 있었어?"));

        assertThat(res.followUp()).isEqualTo(new MarketQuestionFollowUp("DATE", "DAY_NEWS", "애플", "그날"));
    }

    @Test
    void 되물은_뒤_날짜만_답하면_앞_질문의_종목과_유형으로_이어서_답한다() {
        LocalDate yesterday = KST_TODAY.minusDays(1);
        // "어제" 한 마디는 분류기 입장에선 UNKNOWN 이고 periodHint 만 있다
        stubIntent("UNKNOWN", null, "어제");
        stubAnswer("어제 애플은 신제품을 발표했어요.");
        stubApple();
        when(stockPriceHistoryMapper.findMaxChangeDay(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(marketNewsLookupService.findNewsForDate("AAPL", "애플", yesterday))
                .thenReturn(List.of(MarketNewsRow.builder().title("Apple unveils").build()));
        when(marketNewsLookupService.findFilingsForDate(any(), any())).thenReturn(List.of());

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest(
                "어제", new MarketQuestionFollowUp("DATE", "DAY_NEWS", "애플", "요즘")));

        assertThat(res.questionType()).isEqualTo("DAY_NEWS");
        assertThat(res.stockNm()).isEqualTo("애플");
        assertThat(res.followUp()).isNull();
        verify(marketNewsLookupService).findNewsForDate("AAPL", "애플", yesterday);
    }

    @Test
    void 종목을_못_찾으면_STOCK_을_되묻고_다음_답의_종목으로_이어간다() {
        stubIntent("PERIOD_RETURN", "애풀", "올해");
        when(stockResolver.resolve("애풀", null)).thenReturn(new StockResolver.Resolution(null, null, List.of()));

        MarketQuestionResponse first = service.ask(USER, new MarketQuestionRequest("애풀 올해 수익률"));

        assertThat(first.followUp()).isEqualTo(new MarketQuestionFollowUp("STOCK", "PERIOD_RETURN", "애풀", "올해"));

        stubIntent("UNKNOWN", "애플", null);
        stubAnswer("올해 애플 수익률은 10%예요.");
        stubApple();
        when(stockPriceHistoryMapper.findClosestOnOrAfter(eq("AAPL"), any()))
                .thenReturn(Optional.of(priceRow("AAPL", LocalDate.of(2026, 1, 2), "200")));
        when(stockPriceHistoryMapper.findClosestOnOrBefore(eq("AAPL"), any()))
                .thenReturn(Optional.of(priceRow("AAPL", LocalDate.of(2026, 12, 17), "220")));

        MarketQuestionResponse second = service.ask(USER, new MarketQuestionRequest("애플", first.followUp()));

        assertThat(second.questionType()).isEqualTo("PERIOD_RETURN");
        assertThat(second.stockNm()).isEqualTo("애플");
    }

    @Test
    void 가격_데이터가_없으면_PERIOD_를_되묻는다() {
        stubIntent("MAX_DROP_DAY", "애플", "1990년");
        stubApple();
        when(stockPriceHistoryMapper.findMaxChangeDay(any(), any(), any(), any())).thenReturn(Optional.empty());

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest("애플 1990년 가장 많이 하락한 날"));

        assertThat(res.followUp()).isEqualTo(new MarketQuestionFollowUp("PERIOD", "MAX_DROP_DAY", "애플", "1990년"));
    }

    @Test
    void 되물은_뒤_다른_유형의_새_질문을_하면_앞_질문을_섞지_않는다() {
        stubIntent("DIVIDEND_SUMMARY", "코카콜라", null);
        when(stockResolver.resolve("코카콜라", null))
                .thenReturn(new StockResolver.Resolution("KO", "코카콜라", List.of()));
        when(dividendHistoryMapper.findRecentByStockCd("KO", 8)).thenReturn(List.of());

        MarketQuestionResponse res = service.ask(USER, new MarketQuestionRequest(
                "코카콜라 배당 이력", new MarketQuestionFollowUp("DATE", "DAY_NEWS", "애플", "요즘")));

        assertThat(res.questionType()).isEqualTo("DIVIDEND_SUMMARY");
        assertThat(res.stockNm()).isEqualTo("코카콜라");
    }

    @Test
    void 이해하지_못한_질문과_정상_답변에는_followUp_이_없다() {
        stubIntent("UNKNOWN", null, null);

        assertThat(service.ask(USER, new MarketQuestionRequest("오늘 날씨 어때")).followUp()).isNull();
    }

    @Test
    void mergeFollowUp_규칙() {
        MarketQuestionFollowUp prev = new MarketQuestionFollowUp("DATE", "DAY_NEWS", "애플", "요즘");

        // 조각 답: 빈 칸만 앞에서 채우고, 이번 값이 이긴다
        assertThat(MarketQuestionServiceImpl.mergeFollowUp(
                new ExtractedQuestionIntent("UNKNOWN", null, "어제"), prev))
                .isEqualTo(new ExtractedQuestionIntent("DAY_NEWS", "애플", "어제"));
        // 같은 유형에 종목만 바꿈
        assertThat(MarketQuestionServiceImpl.mergeFollowUp(
                new ExtractedQuestionIntent("DAY_NEWS", "테슬라", null), prev))
                .isEqualTo(new ExtractedQuestionIntent("DAY_NEWS", "테슬라", "요즘"));
        // 다른 유형의 새 질문은 그대로
        ExtractedQuestionIntent other = new ExtractedQuestionIntent("PERIOD_RETURN", null, "올해");
        assertThat(MarketQuestionServiceImpl.mergeFollowUp(other, prev)).isSameAs(other);
        // 앞 문맥이 없거나 유형이 엉터리면 그대로
        ExtractedQuestionIntent now = new ExtractedQuestionIntent("UNKNOWN", null, "어제");
        assertThat(MarketQuestionServiceImpl.mergeFollowUp(now, null)).isSameAs(now);
        assertThat(MarketQuestionServiceImpl.mergeFollowUp(
                now, new MarketQuestionFollowUp("DATE", "DROP TABLE", "애플", null))).isSameAs(now);
    }

    private StockPriceHistory priceRow(String stockCd, LocalDate dt, String close) {
        return StockPriceHistory.builder()
                .stockCd(stockCd).priceDt(dt)
                .closePrice(new BigDecimal(close)).highPrice(new BigDecimal(close)).lowPrice(new BigDecimal(close))
                .build();
    }

    @Test void portfolioOverviewDoesNotResolveAnEmptyStock() {
        classify("PORTFOLIO_OVERVIEW", null, null);
        var request = new MarketQuestionRequest("내가 가진 종목들 요새 어때?", null, null,
                new MarketQuestionRequest.CommandContext(1L, null));
        assertThat(service.ask(USER, request).questionType()).isEqualTo("PORTFOLIO_OVERVIEW");
        org.mockito.Mockito.verifyNoInteractions(stockResolver);
    }

    @Test void reviewedExamplesAreFilteredBySimilarity() {
        var rules = List.of(new ReviewedQuestions.Rule("내 계좌 요즘 어때", "PORTFOLIO_OVERVIEW"),
                new ReviewedQuestions.Rule("테슬라 주가", "STOCK_NEWS"));
        assertThat(ReviewedQuestions.hints(rules, "내 계좌 요새 어때?"))
                .contains("PORTFOLIO_OVERVIEW").doesNotContain("테슬라");
    }

    @Test void detailedDayNewsUsesArticlesInsteadOfOnlyCachedSummary() {
        stubApple();
        when(marketNewsLookupService.findDailySummary("AAPL", KST_TODAY)).thenReturn(
                List.of(MarketNewsRow.builder().id(42L).content("기존 요약").build()));
        when(marketNewsLookupService.articleBodies(List.of(42L))).thenReturn(
                List.of(MarketNewsRow.builder().title("기사").content("기사에 담긴 배경").build()));
        stubAnswer("상세한 뉴스");
        var response = service.ask(USER, new MarketQuestionRequest("오늘 애플 뉴스", null, null, null, true, null));
        assertThat(response.answer()).contains("상세한 뉴스");
        verify(aiGatewayClient).chat(eq(MarketAnswerPrompt.SYSTEM),
                org.mockito.ArgumentMatchers.argThat(s -> s.contains("기사에 담긴 배경") && s.contains("6~10문장")));
    }

    // ── MARKET_CALENDAR ──────────────────────────────────────────────────────────

    @Test
    void 개장_여부_질문은_분류_AI없이_일정으로_답한다() {
        var res = service.ask(USER, new MarketQuestionRequest("오늘 한국장 열려?"));
        assertThat(res.questionType()).isEqualTo("MARKET_CALENDAR");
        assertThat(res.answer()).contains("한국장");
        verifyNoInteractions(aiGatewayClient, stockResolver);
    }

    @Test
    void 분류_AI가_MARKET_CALENDAR로_고르면_종목없이_일정으로_답한다() {
        stubIntent("MARKET_CALENDAR", null, "다음 주");
        var res = service.ask(USER, new MarketQuestionRequest("다음주 시장 쉬는 날 있나"));
        assertThat(res.questionType()).isEqualTo("MARKET_CALENDAR");
        assertThat(res.followUp()).isNull();
        verifyNoInteractions(stockResolver);
    }

    @Test
    void 모호한_명령에서도_일정_질문은_기억하고_답한다() {
        var res = service.ask(USER, ambiguous("다음 FOMC 언제야?"));
        assertThat(res.questionType()).isEqualTo("MARKET_CALENDAR");
        verify(collector).rememberCommand(USER, "다음 FOMC 언제야?", "MARKET_CALENDAR");
        verifyNoInteractions(aiGatewayClient);
    }

    @Test
    void DAY_NEWS에서_휴장일이면_추측하지_않고_휴장_이유를_답한다() {
        var newYear = new com.investment.portal.domain.entity.calendar.MarketHoliday("US", LocalDate.of(2027, 1, 1),
                "New Year's Day", "CLOSED", null, null, null, null, null);
        when(calendarMapper.findHolidays(any(), any(), any())).thenReturn(List.of(newYear));
        stubIntent("DAY_NEWS", "애플", "2027-01-01");
        stubApple();
        when(stockPriceHistoryMapper.findMaxChangeDay(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(marketNewsLookupService.findNewsForDate(any(), any(), any())).thenReturn(List.of());
        when(marketNewsLookupService.findFilingsForDate(any(), any())).thenReturn(List.of());

        var res = service.ask(USER, new MarketQuestionRequest("애플 2027-01-01에 어땠는지 알려줘"));

        assertThat(res.answer()).contains("신정으로 미국 증시가 휴장했어요").doesNotContain("휴장일이었거나");
    }

    @Test
    void DAY_NEWS_사실에_휴장_이유를_넣는다() {
        var seollal = new com.investment.portal.domain.entity.calendar.MarketHoliday("KR", LocalDate.of(2027, 1, 1),
                "신정", "CLOSED", null, null, null, null, null);
        when(calendarMapper.findHolidays(any(), any(), any())).thenReturn(List.of(seollal));
        stubIntent("DAY_NEWS", "삼성전자", "2027-01-01");
        stubAnswer("휴장이었어요.");
        when(stockResolver.resolve(eq("삼성전자"), any()))
                .thenReturn(new StockResolver.Resolution("005930.KS", "삼성전자", List.of()));
        when(stockPriceHistoryMapper.findMaxChangeDay(any(), any(), any(), any())).thenReturn(Optional.empty());
        when(marketNewsLookupService.findNewsForDate(any(), any(), any()))
                .thenReturn(List.of(MarketNewsRow.builder().title("삼성 소식").build()));
        when(marketNewsLookupService.findFilingsForDate(any(), any())).thenReturn(List.of());

        service.ask(USER, new MarketQuestionRequest("삼성전자 2027-01-01에 어땠는지 알려줘"));

        ArgumentCaptor<String> userMessage = ArgumentCaptor.forClass(String.class);
        verify(aiGatewayClient).chat(eq(MarketAnswerPrompt.SYSTEM), userMessage.capture());
        assertThat(userMessage.getValue()).contains("이날은 신정으로 한국 증시가 휴장했어요 (거래 없음)");
    }

    @Test
    void DAY_NEWS_단축_거래일이면_거래_시간을_사실에_넣는다() {
        LocalDate day = LocalDate.of(2027, 1, 1);
        var late = new com.investment.portal.domain.entity.calendar.MarketHoliday("KR", day,
                "새해 첫 거래일", "LATE_OPEN", null, null, null,
                day.atTime(10, 0), day.atTime(15, 30));
        when(calendarMapper.findHolidays(any(), any(), any())).thenReturn(List.of(late));
        stubIntent("DAY_NEWS", "삼성전자", "2027-01-01");
        stubAnswer("올랐어요.");
        when(stockResolver.resolve(eq("삼성전자"), any()))
                .thenReturn(new StockResolver.Resolution("005930.KS", "삼성전자", List.of()));
        when(stockPriceHistoryMapper.findMaxChangeDay(any(), any(), any(), any()))
                .thenReturn(Optional.of(StockPriceMoveRow.builder().priceDt(day)
                        .prevClose(new BigDecimal("100")).closePrice(new BigDecimal("101"))
                        .changePct(new BigDecimal("1.0")).build()));
        when(marketNewsLookupService.findNewsForDate(any(), any(), any())).thenReturn(List.of());
        when(marketNewsLookupService.findFilingsForDate(any(), any())).thenReturn(List.of());

        service.ask(USER, new MarketQuestionRequest("삼성전자 2027-01-01에 어땠는지 알려줘"));

        ArgumentCaptor<String> userMessage = ArgumentCaptor.forClass(String.class);
        verify(aiGatewayClient).chat(eq(MarketAnswerPrompt.SYSTEM), userMessage.capture());
        assertThat(userMessage.getValue()).contains("- 거래 시간: 새해 첫 거래일 지연 개장 (2027-01-01 10:00~2027-01-01 15:30, 한국 시간)");
    }
}
