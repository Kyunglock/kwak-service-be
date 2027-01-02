package com.investment.portal.application.service.qa;

import com.investment.analyzer.market_analyzer.application.service.news.NewsService;
import com.investment.analyzer.market_analyzer.domain.entity.dividend.DividendHistory;
import com.investment.analyzer.market_analyzer.domain.repository.dividend.DividendHistoryMapper;
import com.investment.portal.application.dto.qa.MarketNewsRow;
import com.investment.portal.application.dto.qa.MarketQuestionRequest;
import com.investment.portal.application.dto.qa.MarketQuestionFollowUp;
import com.investment.portal.application.dto.qa.MarketQuestionResponse;
import com.investment.portal.application.dto.qa.SecFilingRow;
import com.investment.portal.application.dto.stock.StockPriceMoveRow;
import com.investment.portal.application.service.calendar.MarketCalendarService;
import com.investment.portal.application.service.trade.StockResolver;
import com.investment.portal.domain.entity.history.stockPrice.StockPriceHistory;
import com.investment.portal.domain.repository.stock.StockPriceHistoryMapper;
import com.investment.portal.domain.repository.stock.StockRef;
import kwak.common.ai.AiGatewayClient;
import kwak.common.application.event.ActivityEvent;
import kwak.common.collector.CollectorGatewayClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 시장 전체 브리핑은 저장된 요약을 사용한다. 종목 질문에서는 로컬 LLM을 "의도 추출"과 "서술" 두 번만 부르고,
 * 실제 수치는 전부 결정적인 매퍼 쿼리로 계산한다 — TradeCaptureServiceImpl 이
 * 매매기록 추출에서 LLM에게 숫자를 그대로 믿지 않는 것과 같은 이유다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MarketQuestionServiceImpl implements MarketQuestionService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy년 M월 d일");
    private static final DateTimeFormatter SOURCE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 기사 본문이 긴 경우(본문 보강된 시황 기사 등) 서술 프롬프트가 길어지지 않게 자른다. */
    static final int NEWS_CONTENT_MAX_CHARS = 1400;

    static final String UNKNOWN_MESSAGE = """
            주식과 투자 관련 질문에 답할 수 있어요. 이렇게 물어봐 주세요.
            · 오늘 미장 어땠어?
            · 오늘 한국장 열려? 다음 FOMC 언제야?
            · 엔비디아 요즘 무슨 일 있어?
            · 애플 어제 무슨 일 있었어?
            · 올해 애플이 가장 많이 하락한 날 무슨 일이 있었어?
            · 테슬라 올해 수익률 얼마야?
            · 엔비디아 올해 최고가는?
            · 코카콜라 배당 이력 알려줘""";

    static final String ACTION_TYPE = "AI_QA_ASK";
    static final String TARGET_TYPE = "QUESTION_TYPE";
    static final String OUTCOME_FAILED = "FAILED";

    private final AiGatewayClient aiGatewayClient;
    private final StockResolver stockResolver;
    private final StockAliasService stockAliasService;
    private final PeriodHintResolver periodHintResolver;
    private final QuestionIntentParser intentParser;
    private final StockPriceHistoryMapper stockPriceHistoryMapper;
    private final DividendHistoryMapper dividendHistoryMapper;
    private final MarketNewsLookupService marketNewsLookupService;
    private final ApplicationEventPublisher eventPublisher;
    private final NewsService newsService;
    private final HoldingsNewsService holdingsNewsService;
    private final CollectorGatewayClient collector;
    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final MarketCalendarAnswerer calendarAnswerer;
    private final MarketCalendarService calendar;

    // 시황 질문에서만 구글의 기본 주식을 C주로 정한다. 매매 기록의 종목 해석에는 적용하지 않는다.
    private static final Pattern GOOGLE = Pattern.compile(
            "(?i)(?:구글|규글|google|알파벳(?=\\s*[AC](?![a-z])))(?:\\s*(?:클래스\\s*)?([AC])(?![a-z])주?)?"
            + "|(?<![a-z])GOOG(L?)(?![a-z])");

    private static String normalizeGoogle(String text) {
        return GOOGLE.matcher(text).replaceAll(m ->
                "A".equalsIgnoreCase(m.group(1)) || "L".equalsIgnoreCase(m.group(2)) ? "GOOGL" : "GOOG");
    }

    private static final Pattern GOOGLE_STATUS = Pattern.compile(
            "^(?:(어제|오늘|그제)\\s*)?(GOOGL?)(?:은|는|이|가)?\\s*(어제|오늘|그제)?\\s*"
            + "(?:어때|어땠어|어땟어|어떤가)요?[?？!.]*$");

    // 날짜와 종목이 명시된 단순 뉴스 요청은 분류 AI를 거치지 않는다.
    private static final Pattern RECENT_NEWS = Pattern.compile(
            "^([가-힣A-Za-z0-9.&-]+(?:\\s+[가-힣A-Za-z0-9.&-]+)*?)(?:의|은|는)?\\s*(?:최근|최신)\\s*"
            + "(?:뉴스|소식|이슈)(?:\\s*(?:좀|요약|정리|해|알려|보여|줘|주세요|요))*[?？!.]*$");

    private static final Pattern SIMPLE_NEWS = Pattern.compile(
            "^(?:(어제|오늘|그제)\\s*)?([가-힣A-Za-z0-9.-]+?)(?:의|은|는)?\\s*(어제|오늘|그제)?\\s*"
            + "(?:뉴스|소식|무슨\\s*일)(?:\\s*(?:좀|요약|해|알려|보여|줘|주세요|있었어|있어|야|는|가|요))*[?？!.]*$");

    private static final Pattern BRIEFING = Pattern.compile(
            "^(어제나오늘|어제|오늘)?(?:밤)?(?:미장|미국(?:장|시장|증시|주식시장)|뉴욕증시)"
            + "(?:은|는|이|가)?(오늘|어제)?(?:어때|어땠|어떻|어떤|어땟|요약|시황|브리핑|상황|분위기|흐름|마감|알려|정리|무슨일|뉴스)");

    /** 처리 결과(판정된 질문 유형, 장애면 FAILED)와 함께 질문 원문을 활동로그에 남긴다 —
     * UNKNOWN 으로 떨어진 질문을 모아 봐야 지원 유형·트리거를 넓힐 근거가 생긴다. */
    @Override
    public MarketQuestionResponse ask(String userId, MarketQuestionRequest request) {
        String outcome = OUTCOME_FAILED;
        try {
            MarketQuestionResponse response;
            if (request.holdingsNewsPortfolioId() != null) {
                response = request.wantsDetails() || request.holdingTicker() != null
                        ? holdingsNewsService.answer(userId, request.holdingsNewsPortfolioId(), request.wantsDetails(), request.holdingTicker())
                        : holdingsNewsService.answer(userId, request.holdingsNewsPortfolioId());
            } else if (request.commandContext() != null && request.followUp() == null) {
                response = resolveCommand(userId, request);
            } else if (isStockConfirm(request.followUp())) {
                response = confirmStock(userId, request);
            } else {
                response = answer(userId, request);
            }
            outcome = response.questionType();
            return response;
        } finally {
            eventPublisher.publishEvent(ActivityEvent.of(
                    userId, ACTION_TYPE, TARGET_TYPE, outcome, request.text()));
        }
    }

    private static final Pattern YES = Pattern.compile(
            "(?i)(?:네|넵|예|응|어|ㅇㅇ|맞아|맞아요|맞습니다|그래|yes|y)+");
    private static final Pattern NO = Pattern.compile(
            "(?i)(?:아니|아니요|아니오|아뇨|아냐|아니야|틀려|틀렸어|no|n)(?:요)?");

    private static boolean isStockConfirm(MarketQuestionFollowUp followUp) {
        return followUp != null && followUp.candidateStockCd() != null
                && MarketQuestionFollowUp.AWAITING_STOCK_CONFIRM.equals(followUp.awaiting());
    }

    /** "애플(AAPL) 맞나요?"에 대한 답. 맞다고 한 표현만 별칭으로 남기고 원래 질문을 이어 처리한다. */
    private MarketQuestionResponse confirmStock(String userId, MarketQuestionRequest request) {
        MarketQuestionFollowUp asked = request.followUp();
        String reply = request.text().replaceAll("[\\s.,!?~]", "");
        if (YES.matcher(reply).matches()) {
            // 클라이언트가 돌려보낸 값이므로 종목 마스터에서 다시 확인한다
            StockResolver.Resolution confirmed = stockResolver.resolve(null, asked.candidateStockCd());
            if (confirmed.isResolved()) {
                stockAliasService.remember(userId, asked.stockName(), confirmed.stockCd());
                // "네"는 검색어가 될 수 없으므로 질문 원문 자리는 비운다
                return execute(userId, new ExtractedQuestionIntent(asked.questionType(), confirmed.stockCd(),
                        asked.periodHint()), null, false, null, false);
            }
        }
        if (NO.matcher(reply).matches()) {
            return reAsk(null, QuestionType.fromRaw(asked.questionType()),
                    "그럼 어떤 종목인지 알려 주세요. 예: 애플, AAPL", MarketQuestionFollowUp.AWAITING_STOCK,
                    new ExtractedQuestionIntent(asked.questionType(), null, asked.periodHint()));
        }
        return answer(userId, request);   // "아니 테슬라"처럼 다른 말을 했으면 새 입력으로 본다
    }

    private MarketQuestionResponse resolveCommand(String userId, MarketQuestionRequest request) {
        String question = normalizeGoogle(request.text().strip());
        if (MarketCalendarAnswerer.matches(question)) {
            return new Command(collector, userId, question).remember(calendarAnswerer.answer(question, null));
        }
        String hints = "";
        try {
            hints = collector.commandHints(userId, question).entrySet().stream().limit(3)
                    .map(e -> e.getKey() + " — " + e.getValue()).collect(Collectors.joining("\n"));
        } catch (RuntimeException e) {
            log.warn("명령 검색 실패, 기본 분류 사용 ({})", e.getClass().getSimpleName());
        }
        try {
            String reviewed = ReviewedQuestions.hints(ReviewedQuestions.list(db, userId), question);
            if (!reviewed.isBlank()) hints = "관리자 검토 예시 (우선 참고)\n" + reviewed + "\n" + hints;
        } catch (org.springframework.dao.DataAccessException e) {
            log.warn("검토 예시 조회 실패, 기존 분류 사용 ({})", e.getClass().getSimpleName());
        }
        var context = request.commandContext();
        var intent = intentParser.parse(askLlm(QuestionIntentExtractionPrompt.COMMAND,
                "유사한 명령 예시\n" + hints + "\n\n사용자 질문\n" + question));
        var command = new Command(collector, userId, question);
        if ("MARKET_BRIEFING".equals(intent.questionType())) {
            LocalDate day = intent.periodHint() == null ? LocalDate.now(KST)
                    : periodHintResolver.resolveDay(intent.periodHint()).orElse(null);
            if (day == null) return softAnswer(null, QuestionType.UNKNOWN, UNKNOWN_MESSAGE);
            return marketBriefing(day, command);
        }
        if ("PORTFOLIO_OVERVIEW".equals(intent.questionType())) {
            if (context.portfolioId() == null) {
                return softAnswer(null, QuestionType.UNKNOWN, "분석할 포트폴리오를 선택해 주세요.");
            }
            // 보유 수량과 가격은 인증된 포트폴리오 API에서 가져와 화면에서 계산한다.
            return new MarketQuestionResponse("PORTFOLIO_OVERVIEW", null,
                    "선택한 포트폴리오의 보유 종목 흐름을 확인할게요.", List.of());
        }
        if ("HOLDINGS_NEWS".equals(intent.questionType())) {
            if (context.portfolioId() == null) {
                return softAnswer(null, QuestionType.UNKNOWN, "보유 종목을 확인할 포트폴리오를 선택해 주세요.");
            }
            var result = holdingsNewsService.answer(userId, context.portfolioId(), request.wantsDetails(), request.holdingTicker());
            return result.sources().isEmpty() ? result : command.remember(result);
        }
        if (QuestionType.fromRaw(intent.questionType()) == QuestionType.UNKNOWN) {
            return softAnswer(null, QuestionType.UNKNOWN, UNKNOWN_MESSAGE);
        }
        if (QuestionType.fromRaw(intent.questionType()) == QuestionType.MARKET_CALENDAR) {
            return command.remember(calendarAnswerer.answer(question, intent.periodHint()));
        }
        // 모델이 원문에 없는 종목을 추측했을 때 다른 회사의 정보를 답하거나 학습하지 않는다.
        String stock = intent.stockName();
        if (stock == null) {
            stock = context.stockCd();
        } else if (!question.toUpperCase(java.util.Locale.ROOT).contains(stock.toUpperCase(java.util.Locale.ROOT))) {
            stock = null;
        }
        if (stock == null || stock.isBlank()) {
            return reAsk(null, QuestionType.fromRaw(intent.questionType()),
                    "어떤 종목인지 알려 주세요. 예: 애플, GOOG", MarketQuestionFollowUp.AWAITING_STOCK,
                    new ExtractedQuestionIntent(intent.questionType(), null, intent.periodHint()));
        }
        return execute(userId, new ExtractedQuestionIntent(intent.questionType(), stock, intent.periodHint()),
                question, true, command, request.wantsDetails());
    }

    /** 완료된 명령의 유형만 기억한다. 뉴스는 같은 조회에서 얻은 기사를 바탕으로 설명한다. */
    private record Command(CollectorGatewayClient collector, String userId, String question) {
        MarketQuestionResponse remember(MarketQuestionResponse result) {
            try {
                collector.rememberCommand(userId, question, result.questionType());
            } catch (RuntimeException e) {
                log.warn("명령 등록 실패 ({})", e.getClass().getSimpleName());
            }
            return result;
        }

        MarketQuestionResponse facts(QuestionType type, String stock, String facts,
                                     List<MarketQuestionResponse.Source> sources) {
            String headlines = sources.stream().map(MarketQuestionResponse.Source::title)
                    .filter(title -> title != null && !title.isBlank()).distinct().limit(2)
                    .map(title -> "· " + title).collect(Collectors.joining("\n"));
            String answer = facts.strip().replaceAll("(?m)^- ", "");
            if (!headlines.isEmpty()) answer += "\n\n관련 기사·공시\n" + headlines;
            return remember(new MarketQuestionResponse(type.name(), stock, answer, sources));
        }
    }

    private MarketQuestionResponse answer(String userId, MarketQuestionRequest request) {
        // 일정 질문은 브리핑보다 먼저 본다 — "오늘 미장 열려?"는 시황이 아니라 개장 여부다
        if (request.followUp() == null && MarketCalendarAnswerer.matches(request.text())) {
            return calendarAnswerer.answer(request.text().strip(), null);
        }
        var briefing = BRIEFING.matcher(request.text().replaceAll("\\s+", ""));
        if (briefing.find()) {
            boolean yesterday = "어제".equals(briefing.group(1)) || "어제".equals(briefing.group(2));
            return marketBriefing(LocalDate.now(KST).minusDays(yesterday ? 1 : 0));
        }
        String question = normalizeGoogle(request.text().strip());
        if (request.followUp() == null && question.matches("GOOGL?\\s*[?？!]*")) {
            question = question.replaceFirst("[?？!]*$", " 뉴스");
        }
        var related = Pattern.compile("^([A-Za-z0-9.-]{1,20}) 최근 ([1-9][0-9]{0,2})일 뉴스와 주요 이슈 알려줘$").matcher(question);
        if (request.followUp() == null && related.matches()) {
            return execute(userId, new ExtractedQuestionIntent("STOCK_NEWS", related.group(1),
                    "최근 " + related.group(2) + "일"), question, false, null, request.wantsDetails());
        }
        var recent = RECENT_NEWS.matcher(question);
        if (request.followUp() == null && recent.matches()
                && !recent.group(1).matches(".*(보유|내 종목|포트폴리오|미장|증시).*")) {
            return execute(userId, new ExtractedQuestionIntent("STOCK_NEWS", recent.group(1), "최근"),
                    question, false, null, request.wantsDetails());
        }
        var simple = GOOGLE_STATUS.matcher(question);
        boolean matched = simple.matches() || simple.usePattern(SIMPLE_NEWS).matches();
        boolean daily = matched && (simple.group(1) != null || simple.group(3) != null);
        boolean googleNews = matched && ("GOOG".equals(simple.group(2)) || "GOOGL".equals(simple.group(2)));
        ExtractedQuestionIntent extracted = daily || googleNews
                ? new ExtractedQuestionIntent(daily ? "DAY_NEWS" : "STOCK_NEWS", simple.group(2),
                        simple.group(1) != null ? simple.group(1) : simple.group(3))
                : mergeFollowUp(intentParser.parse(askLlm(QuestionIntentExtractionPrompt.SYSTEM,
                        QuestionIntentExtractionPrompt.USER_PREFIX + question)), request.followUp());
        return execute(userId, extracted, question, daily, null, request.wantsDetails());
    }

    private MarketQuestionResponse execute(String userId, ExtractedQuestionIntent extracted, String question,
                                           boolean daily, Command command, boolean detailed) {
        QuestionType type = QuestionType.fromRaw(extracted.questionType());

        if (type == QuestionType.UNKNOWN) {
            return softAnswer(null, QuestionType.UNKNOWN, UNKNOWN_MESSAGE);
        }
        if (type == QuestionType.MARKET_CALENDAR) {
            var result = calendarAnswerer.answer(question, extracted.periodHint());
            return command == null ? result : command.remember(result);
        }

        StockResolver.Resolution resolution = stockAliasService.resolve(userId,
                extracted.stockName() == null ? null : normalizeGoogle(extracted.stockName()));
        if (!resolution.isResolved()) {
            Optional<StockRef> guess = guessStock(extracted.stockName(), resolution.candidates());
            if (guess.isPresent()) {
                return askStockConfirm(type, extracted, guess.get());
            }
            return reAsk(null, type, unresolvedStockMessage(extracted.stockName(), resolution.candidates()),
                    MarketQuestionFollowUp.AWAITING_STOCK, extracted);
        }

        String stockCd = resolution.stockCd();
        String stockNm = resolution.stockNm();

        if (type == QuestionType.DAY_NEWS) {
            return answerDayNews(stockCd, stockNm, extracted, question, daily, command, detailed);
        }
        if (type == QuestionType.STOCK_NEWS) {
            return answerStockNews(stockCd, stockNm, extracted.periodHint(), question, command, detailed);
        }

        PeriodHintResolver.DateRange range = periodHintResolver.resolve(extracted.periodHint());

        String facts = null;
        LocalDate newsTargetDate = null;

        switch (type) {
            case MAX_DROP_DAY -> {
                Optional<StockPriceMoveRow> row =
                        stockPriceHistoryMapper.findMaxChangeDay(stockCd, range.start(), range.end(), "DROP");
                if (row.isEmpty()) {
                    return noPriceData(stockNm, type, extracted);
                }
                facts = moveFacts(stockNm, row.get(), "하락");
                newsTargetDate = row.get().getPriceDt();
            }
            case MAX_GAIN_DAY -> {
                Optional<StockPriceMoveRow> row =
                        stockPriceHistoryMapper.findMaxChangeDay(stockCd, range.start(), range.end(), "GAIN");
                if (row.isEmpty()) {
                    return noPriceData(stockNm, type, extracted);
                }
                facts = moveFacts(stockNm, row.get(), "상승");
                newsTargetDate = row.get().getPriceDt();
            }
            case PERIOD_RETURN -> {
                Optional<StockPriceHistory> startRow = stockPriceHistoryMapper.findClosestOnOrAfter(stockCd, range.start());
                Optional<StockPriceHistory> endRow = stockPriceHistoryMapper.findClosestOnOrBefore(stockCd, range.end());
                if (startRow.isEmpty() || endRow.isEmpty()) {
                    return noPriceData(stockNm, type, extracted);
                }
                facts = returnFacts(stockNm, startRow.get(), endRow.get());
            }
            case PERIOD_HIGH_LOW -> {
                Optional<StockPriceHistory> high = stockPriceHistoryMapper.findPeriodHighDay(stockCd, range.start(), range.end());
                Optional<StockPriceHistory> low = stockPriceHistoryMapper.findPeriodLowDay(stockCd, range.start(), range.end());
                if (high.isEmpty() && low.isEmpty()) {
                    return noPriceData(stockNm, type, extracted);
                }
                facts = highLowFacts(stockNm, high, low);
            }
            case DIVIDEND_SUMMARY -> {
                List<DividendHistory> dividends = dividendHistoryMapper.findRecentByStockCd(stockCd, 8);
                if (dividends.isEmpty()) {
                    return softAnswer(stockNm, type, "%s 종목의 배당 이력을 찾지 못했어요.".formatted(stockNm));
                }
                facts = dividendFacts(stockNm, dividends);
            }
            default -> {
                return softAnswer(stockNm, type, "이 질문은 아직 지원하지 않아요.");
            }
        }

        List<MarketNewsRow> news = newsTargetDate == null
                ? List.of()
                : marketNewsLookupService.findNewsForDate(stockCd, stockNm, newsTargetDate);
        // 최대 하락·상승일에는 그날 공시도 근거로 쓴다 (실적 발표 다음 날 급락 등)
        List<SecFilingRow> filings = newsTargetDate == null
                ? List.of()
                : marketNewsLookupService.findFilingsForDate(stockCd, newsTargetDate);

        if (command != null) return command.facts(type, stockNm, facts, sources(news, filings));
        String userMessage = "FACTS:\n" + facts
                + section("NEWS", newsFacts(news))
                + section("FILINGS", filingFacts(filings));
        return narrate(type, stockNm, userMessage, sources(news, filings));
    }

    /**
     * 특정 하루의 소식. 그날 등락(시세가 있으면) + 그날 기사 + 그날 8-K 공시를 사실로 넘긴다.
     * 셋 다 없으면 LLM 을 부르지 않는다 — 근거 없이 서술을 시키면 지어낼 여지만 남는다.
     */
    private MarketQuestionResponse answerDayNews(String stockCd, String stockNm, ExtractedQuestionIntent extracted,
                                                 String question, boolean daily, Command command, boolean detailed) {
        Optional<LocalDate> day = periodHintResolver.resolveDay(extracted.periodHint());
        if (day.isEmpty() && periodHintResolver.isRecentHint(extracted.periodHint())) {
            // "요즘", "이번 주"를 하루 질문으로 분류한 경우 — 되묻지 않고 최근 소식으로 답한다
            return answerStockNews(stockCd, stockNm, extracted.periodHint(), question, command, detailed);
        }
        if (day.isEmpty()) {
            return reAsk(stockNm, QuestionType.DAY_NEWS,
                    "어느 날의 소식인지 알려주세요. 예: 어제, 12월 15일, 지난 금요일",
                    MarketQuestionFollowUp.AWAITING_DATE, extracted);
        }
        LocalDate date = day.get();
        List<MarketNewsRow> linked = List.of();
        if (daily) {
            List<MarketNewsRow> cached = marketNewsLookupService.findDailySummary(stockCd, date);
            if (!cached.isEmpty()) {
                linked = marketNewsLookupService.articleBodies(cached.stream().map(MarketNewsRow::getId).toList());
            }
            if (!cached.isEmpty() && linked.isEmpty()) {
                String displayName = switch (stockCd) {
                    case "GOOG" -> "알파벳 C (GOOG)";
                    case "GOOGL" -> "알파벳 A (GOOGL)";
                    default -> stockNm;
                };
                String answer = "%s %s 뉴스\n%s".formatted(date.format(DATE_FMT), displayName, cached.get(0).getContent());
                var result = new MarketQuestionResponse(QuestionType.DAY_NEWS.name(), stockNm, answer, sources(cached, List.of()));
                return command == null ? result : command.remember(result);
            }
        }

        // 시작일=종료일로 부르면 그날 하루의 전일 대비 등락이 나온다(LAG 은 기간 밖 전일까지 본다)
        Optional<StockPriceMoveRow> move = stockPriceHistoryMapper.findMaxChangeDay(stockCd, date, date, "DROP");
        List<MarketNewsRow> news = linked.isEmpty() ? marketNewsLookupService.findNewsForDate(stockCd, stockNm, date) : linked;
        List<SecFilingRow> filings = marketNewsLookupService.findFilingsForDate(stockCd, date);

        Optional<MarketCalendarService.Session> session = sessionOf(stockCd, date);
        if (move.isEmpty() && news.isEmpty() && filings.isEmpty()) {
            String closed = session.filter(s -> !s.trading()).map(s -> " 이날은 " + closedReason(s) + ".")
                    .orElse(" 아직 모인 기사가 없을 수 있어요.");
            return softAnswer(stockNm, QuestionType.DAY_NEWS,
                    "%s의 %s 소식을 찾지 못했어요.%s".formatted(stockNm, date.format(DATE_FMT), closed));
        }

        String facts = move
                .map(m -> moveFacts(stockNm, m, direction(m.getChangePct())))
                .orElseGet(() -> noTradeFacts(stockNm, date, session))
                + shortSessionFact(session);
        String userMessage = "FACTS:\n" + facts
                + section("NEWS", newsFacts(news))
                + section("FILINGS", filingFacts(filings));
        return narrateNews(QuestionType.DAY_NEWS, stockNm, userMessage, sources(news, filings), command, detailed);
    }

    /**
     * 최근 소식. 기간(기본 최근 7일) 안의 기사·공시를 collector 검색으로 종목·기간을 걸어 찾고,
     * 질문과 가까운 순 상위 몇 건을 근거로 서술한다.
     * 검색이 비거나 실패하면(한국 종목, 색인 시작일 이전 기간, collector 장애) 기간 마지막 날의
     * 기사·공시를 기존 경로(종목 연결 → 키워드 → 즉석 수집)로 찾는다. 그래도 없으면 LLM 을 부르지 않는다.
     */
    private MarketQuestionResponse answerStockNews(String stockCd, String stockNm, String periodHint, String question, Command command, boolean detailed) {
        PeriodHintResolver.DateRange range = periodHintResolver.resolveRecent(periodHint);
        String period = range.start().equals(range.end())
                ? range.start().format(DATE_FMT)
                : range.start().format(DATE_FMT) + " ~ " + range.end().format(DATE_FMT);
        String query = question == null || question.contains(stockNm) ? question : stockNm + " " + question;

        List<CollectorGatewayClient.SearchHit> hits =
                marketNewsLookupService.searchStockNews(stockCd, query, range.start(), range.end());
        if (!hits.isEmpty()) {
            List<CollectorGatewayClient.SearchHit> newsHits = hits.stream().filter(h -> !"FILING".equals(h.kind())).toList();
            List<CollectorGatewayClient.SearchHit> filingHits = hits.stream().filter(h -> "FILING".equals(h.kind())).toList();
            var bodies = marketNewsLookupService.articleBodies(newsHits.stream()
                    .map(CollectorGatewayClient.SearchHit::id).toList());
            String userMessage = "FACTS:\n" + periodFacts(stockNm, period)
                    + section("NEWS", hitFacts(newsHits, bodies, detailed))
                    + section("FILINGS", hitFacts(filingHits, List.of(), detailed));
            return narrateNews(QuestionType.STOCK_NEWS, stockNm, userMessage, hitSources(hits), command, detailed);
        }

        var articles = marketNewsLookupService.recentArticles(stockCd, range.start(), range.end());
        if (!articles.isEmpty()) {
            String facts = "FACTS:\n" + periodFacts(stockNm, period) + section("NEWS", newsFacts(articles));
            return narrateNews(QuestionType.STOCK_NEWS, stockNm, facts, sources(articles, List.of()), command, detailed);
        }
        LocalDate lastDay = range.end();
        List<MarketNewsRow> news = marketNewsLookupService.findNewsForDate(stockCd, stockNm, lastDay);
        List<SecFilingRow> filings = marketNewsLookupService.findFilingsForDate(stockCd, lastDay);
        if (news.isEmpty() && filings.isEmpty()) {
            return softAnswer(stockNm, QuestionType.STOCK_NEWS,
                    "%s의 %s 소식을 찾지 못했어요. 아직 모인 기사가 없을 수 있어요.".formatted(stockNm, period));
        }
        String userMessage = "FACTS:\n" + periodFacts(stockNm, period)
                + "- 참고: 기간 전체에서는 찾지 못해 " + lastDay.format(DATE_FMT) + " 하루의 기사·공시만 모았습니다\n"
                + section("NEWS", newsFacts(news))
                + section("FILINGS", filingFacts(filings));
        return narrateNews(QuestionType.STOCK_NEWS, stockNm, userMessage, sources(news, filings), command, detailed);
    }

    private MarketQuestionResponse marketBriefing(LocalDate date) {
        return marketBriefing(date, null);
    }

    private MarketQuestionResponse marketBriefing(LocalDate date, Command command) {
        var briefing = newsService.getMarketBriefing(date);
        if (briefing == null) {
            return new MarketQuestionResponse("MARKET_BRIEFING", null,
                    date.format(DATE_FMT) + "까지 등록된 미국 증시 요약이 없어요.", List.of());
        }
        String notice = briefing.summaryDt().equals(date) ? ""
                : date.format(DATE_FMT) + " 요약이 없어 가장 최근 브리핑을 보여드려요.\n";
        var sources = briefing.articles().stream()
                .filter(a -> a.title() != null && !a.title().isBlank())
                .map(a -> new MarketQuestionResponse.Source("NEWS", a.title(), a.source(), safeUrl(a.url()),
                        a.publishedAt() == null ? null : a.publishedAt().format(SOURCE_TIME_FMT)))
                .toList();
        var result = new MarketQuestionResponse("MARKET_BRIEFING", null,
                notice + briefing.summaryDt().format(DATE_FMT) + " 미국 증시 요약 (한국 시간)\n" + briefing.summary(), sources);
        return command == null ? result : command.remember(result);
    }

    private MarketQuestionResponse narrateNews(QuestionType type, String stock, String facts,
                                               List<MarketQuestionResponse.Source> sources,
                                               Command command, boolean detailed) {
        String instruction = detailed
                ? "뉴스 설명 요청: 기사별 구체적인 근거, 사건의 경과, 인용된 분석과 향후 일정을 포함해 자료가 충분하면 6~10문장으로 상세히 설명하세요."
                : "뉴스 설명 요청: 제목만 나열하지 말고 기사 내용을 중심으로 자료가 충분하면 4~6문장으로 설명하세요.";
        var result = narrate(type, stock, facts + "\n\n" + instruction, sources);
        return command == null || result.sources().isEmpty() ? result : command.remember(result);
    }

    private MarketQuestionResponse narrate(QuestionType type, String stockNm, String userMessage,
                                           List<MarketQuestionResponse.Source> sources) {
        String answer = askLlm(MarketAnswerPrompt.SYSTEM, userMessage);
        if (answer == null || answer.isBlank()) {
            return softAnswer(stockNm, type, "지금은 답변을 만들지 못했어요. 잠시 후 다시 시도해 주세요.");
        }
        return new MarketQuestionResponse(type.name(), stockNm, answer.trim(), sources);
    }

    private static String section(String name, String body) {
        return body == null || body.isBlank() ? "" : "\n\n" + name + ":\n" + body;
    }

    /** ai 모듈 호출 실패는 매매기록 추출과 동일하게 흡수하지 않고 503로 올린다 —
     * "지금은 못 읽었다"를 사용자에게 알려야 하기 때문이다. */
    private String askLlm(String system, String user) {
        try {
            AiGatewayClient.ChatResponse res = aiGatewayClient.chat(system, user);
            return res == null ? null : res.content();
        } catch (Exception e) {
            log.error("[MarketQuestion] AI 모듈 호출 실패", e);
            throw new MarketQuestionUnavailableException(e);
        }
    }

    /** 확정하지 못한 표현이 가리킬 만한 종목 하나. 없으면 비운다 — 여기서 고른 값은 사용자 확인 전에는 쓰지 않는다. */
    private Optional<StockRef> guessStock(String stockName, List<StockRef> candidates) {
        if (stockName == null || stockName.isBlank() || candidates.size() > 1) {
            return Optional.empty();
        }
        if (candidates.size() == 1) {
            return Optional.of(candidates.get(0));
        }
        try {
            String ticker = intentParser.parse(askLlm(QuestionIntentExtractionPrompt.STOCK_GUESS, stockName)).stockName();
            if (ticker == null) {
                return Optional.empty();
            }
            StockResolver.Resolution found = stockResolver.resolve(null, ticker);
            return found.isResolved()
                    ? Optional.of(new StockRef(found.stockCd(), found.stockNm())) : Optional.empty();
        } catch (MarketQuestionUnavailableException e) {
            return Optional.empty();   // 짐작에 실패하면 기존처럼 종목을 되묻는다
        }
    }

    private MarketQuestionResponse askStockConfirm(QuestionType type, ExtractedQuestionIntent extracted, StockRef stock) {
        String name = StockAliasService.stripParticle(extracted.stockName());
        return new MarketQuestionResponse(type.name(), null,
                "'%s' 종목은 %s (%s)을 말씀하시나요? 맞으면 ‘네’라고 답해 주세요. 다음부터는 바로 찾을게요."
                        .formatted(name, stock.stockNm(), stock.stockCd()), List.of(),
                new MarketQuestionFollowUp(MarketQuestionFollowUp.AWAITING_STOCK_CONFIRM, type.name(),
                        name, extracted.periodHint(), stock.stockCd()));
    }

    private String unresolvedStockMessage(String stockName, List<StockRef> candidates) {
        if (stockName == null || stockName.isBlank()) {
            return "보유 종목 전체가 궁금하신가요? ‘내 포트폴리오 요약’ 또는 종목명을 알려 주세요.";
        }
        if (candidates.isEmpty()) {
            return "'%s' 종목을 찾지 못했어요. 정확한 종목명이나 티커로 다시 알려주세요."
                    .formatted(stockName);
        }
        String names = candidates.stream().map(StockRef::stockNm).collect(Collectors.joining(", "));
        return "'%s'과 비슷한 종목이 여러 개예요: %s. 어느 종목인지 다시 말씀해 주세요.".formatted(stockName, names);
    }

    private MarketQuestionResponse noPriceData(String stockNm, QuestionType type, ExtractedQuestionIntent extracted) {
        return reAsk(stockNm, type,
                "%s 종목의 해당 기간 가격 데이터를 찾지 못했어요. 다른 기간을 알려주세요. 예: 올해, 최근 3개월".formatted(stockNm),
                MarketQuestionFollowUp.AWAITING_PERIOD, extracted);
    }

    /** 되묻기 — 다음 질문에서 이어 처리할 수 있게 지금까지 알아낸 의도를 followUp 에 싣는다. */
    private MarketQuestionResponse reAsk(String stockNm, QuestionType type, String answer,
                                         String awaiting, ExtractedQuestionIntent extracted) {
        MarketQuestionFollowUp followUp = new MarketQuestionFollowUp(
                awaiting, type.name(), extracted.stockName(), extracted.periodHint());
        return new MarketQuestionResponse(type.name(), stockNm, answer, List.of(), followUp);
    }

    /**
     * 되묻기에 대한 답을 앞 질문과 합친다.
     * <ul>
     *   <li>이번 입력이 UNKNOWN(조각뿐)이거나 앞과 같은 유형이면 — 빈 칸(종목·기간)만 앞 질문에서 채운다.</li>
     *   <li>다른 유형의 새 질문이면 — 앞 질문을 버린다. 새 질문에 앞 종목이 섞이면 안 된다.</li>
     * </ul>
     * 이번 입력에 값이 있으면 그 값이 이긴다("애플 말고 테슬라").
     */
    static ExtractedQuestionIntent mergeFollowUp(ExtractedQuestionIntent now, MarketQuestionFollowUp previous) {
        if (previous == null) {
            return now;
        }
        QuestionType prevType = QuestionType.fromRaw(previous.questionType());
        if (prevType == QuestionType.UNKNOWN) {
            return now;
        }
        QuestionType nowType = QuestionType.fromRaw(now.questionType());
        if (nowType != QuestionType.UNKNOWN && nowType != prevType) {
            return now;
        }
        return new ExtractedQuestionIntent(
                prevType.name(),
                firstNonBlank(now.stockName(), previous.stockName()),
                firstNonBlank(now.periodHint(), previous.periodHint()));
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : (b == null || b.isBlank() ? null : b);
    }

    private MarketQuestionResponse softAnswer(String stockNm, QuestionType type, String answer) {
        return new MarketQuestionResponse(type.name(), stockNm, answer, List.of());
    }

    // ── 사실(facts) 조립 — 전부 순수 문자열 포맷팅, LLM 호출 없음 ──────────────────────

    private String moveFacts(String stockNm, StockPriceMoveRow row, String direction) {
        return """
                - 종목: %s
                - 날짜: %s
                - 등락 방향: %s
                - 전일 종가: %s
                - 당일 종가: %s
                - 등락률: %s%%
                """.formatted(
                stockNm, row.getPriceDt().format(DATE_FMT), direction,
                row.getPrevClose(), row.getClosePrice(), row.getChangePct());
    }

    private static String direction(BigDecimal changePct) {
        int sign = changePct == null ? 0 : changePct.signum();
        return sign > 0 ? "상승" : sign < 0 ? "하락" : "보합";
    }

    /** 휴장일이면 그 사실을, 아니면 거래 기록이 없다는 것만 적는다 — 휴장일이라고 추측하지 않는다. */
    private String noTradeFacts(String stockNm, LocalDate date, Optional<MarketCalendarService.Session> session) {
        String price = session.filter(s -> !s.trading())
                .map(s -> "이날은 " + closedReason(s) + " (거래 없음)")
                .orElse("이날 거래 기록이 없습니다 (아직 집계 전일 수 있음)");
        return """
                - 종목: %s
                - 날짜: %s
                - 시세: %s
                """.formatted(stockNm, date.format(DATE_FMT), price);
    }

    /** 단축 거래일이면 바뀐 거래 시간을 사실에 더한다. */
    private static String shortSessionFact(Optional<MarketCalendarService.Session> session) {
        return session.filter(s -> s.status() == MarketCalendarService.Status.EARLY_CLOSE
                        || s.status() == MarketCalendarService.Status.LATE_OPEN)
                .map(s -> "- 거래 시간: %s %s (%s~%s, 한국 시간)\n".formatted(
                        MarketCalendarService.holidayLabel(s.holiday()),
                        s.status() == MarketCalendarService.Status.EARLY_CLOSE ? "조기 폐장" : "지연 개장",
                        s.openKst().format(SOURCE_TIME_FMT), s.closeKst().format(SOURCE_TIME_FMT)))
                .orElse("");
    }

    /** "설날 연휴로 한국 증시가 휴장했습니다" / "주말이라 미국 증시가 열리지 않았습니다" */
    private static String closedReason(MarketCalendarService.Session s) {
        String market = MarketCalendarService.KR.equals(s.market()) ? "한국" : "미국";
        if (s.status() == MarketCalendarService.Status.WEEKEND) {
            return "주말이라 " + market + " 증시가 열리지 않았어요";
        }
        String reason = MarketCalendarService.holidayLabel(s.holiday());
        return reason + MarketCalendarAnswerer.roJosa(reason) + " " + market + " 증시가 휴장했어요";
    }

    /** 일정 테이블을 못 읽어도 소식 답변은 계속한다. */
    private Optional<MarketCalendarService.Session> sessionOf(String stockCd, LocalDate date) {
        try {
            return Optional.of(calendar.session(MarketCalendarService.marketOf(stockCd), date));
        } catch (org.springframework.dao.DataAccessException e) {
            log.warn("휴장일 조회 실패, 휴장 판정 없이 답변 ({})", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private String returnFacts(String stockNm, StockPriceHistory start, StockPriceHistory end) {
        BigDecimal startPrice = start.getClosePrice();
        BigDecimal endPrice = end.getClosePrice();
        BigDecimal returnPct = startPrice.compareTo(BigDecimal.ZERO) == 0
                ? BigDecimal.ZERO
                : endPrice.subtract(startPrice)
                        .divide(startPrice, 6, RoundingMode.HALF_UP)
                        .multiply(BigDecimal.valueOf(100))
                        .setScale(2, RoundingMode.HALF_UP);
        return """
                - 종목: %s
                - 시작일: %s (종가 %s)
                - 종료일: %s (종가 %s)
                - 기간 수익률: %s%%
                """.formatted(
                stockNm, start.getPriceDt().format(DATE_FMT), startPrice,
                end.getPriceDt().format(DATE_FMT), endPrice, returnPct);
    }

    private String highLowFacts(String stockNm, Optional<StockPriceHistory> high, Optional<StockPriceHistory> low) {
        StringBuilder sb = new StringBuilder("- 종목: ").append(stockNm).append("\n");
        high.ifPresent(h -> sb.append("- 최고가: ").append(h.getHighPrice())
                .append(" (").append(h.getPriceDt().format(DATE_FMT)).append(")\n"));
        low.ifPresent(l -> sb.append("- 최저가: ").append(l.getLowPrice())
                .append(" (").append(l.getPriceDt().format(DATE_FMT)).append(")\n"));
        return sb.toString();
    }

    private String dividendFacts(String stockNm, List<DividendHistory> dividends) {
        StringBuilder sb = new StringBuilder("- 종목: ").append(stockNm).append("\n- 최근 배당 이력:\n");
        for (DividendHistory d : dividends) {
            sb.append("  · ").append(d.getExDate().format(DATE_FMT)).append(": ").append(d.getDividend()).append("\n");
        }
        return sb.toString();
    }

    private String periodFacts(String stockNm, String period) {
        return "- 종목: " + stockNm + "\n- 기간: " + period + "\n";
    }

    /** 검색 결과를 서술 프롬프트용 목록으로. 공시 제목에는 이미 종목·서식·항목 이름이 들어 있다. */
    private String hitFacts(List<CollectorGatewayClient.SearchHit> hits, List<MarketNewsRow> bodies, boolean detailed) {
        StringBuilder sb = new StringBuilder();
        int i = 1;
        for (CollectorGatewayClient.SearchHit h : hits) {
            sb.append(i++).append(". ").append(h.title());
            String when = displayTime(h.publishedAt());
            String meta = String.join(", ", Stream.of(h.source(), when)
                    .filter(x -> x != null && !x.isBlank()).toList());
            if (!meta.isEmpty()) {
                sb.append(" (").append(meta).append(")");
            }
            sb.append("\n");
            String summary = h.summary() == null ? "" : h.summary().strip();
            String content = bodies.stream()
                    .filter(row -> row.getId() != null && row.getId().equals(h.id())
                            && (h.title().equals(row.getTitle()) || (h.url() != null && h.url().equals(row.getUrl()))))
                    .map(MarketNewsRow::getContent).filter(body -> body != null && body.length() > summary.length())
                    .findFirst().orElse(summary);
            if (!content.isBlank()) {
                sb.append("   ").append(abbreviate(content.strip(), detailed ? 2200 : NEWS_CONTENT_MAX_CHARS)).append("\n");
            }
        }
        return sb.toString();
    }

    private List<MarketQuestionResponse.Source> hitSources(List<CollectorGatewayClient.SearchHit> hits) {
        return hits.stream()
                .map(h -> new MarketQuestionResponse.Source(
                        "FILING".equals(h.kind()) ? "FILING" : "NEWS",
                        h.title(), h.source(), safeUrl(h.url()), displayTime(h.publishedAt())))
                .toList();
    }

    /** "2026-12-18T06:30:00+09:00" → "2026-12-18 06:30" (KST). 날짜만 있으면(공시 접수일) 그대로. */
    static String displayTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw)
                    .atZoneSameInstant(KST)
                    .format(SOURCE_TIME_FMT);
        } catch (DateTimeParseException e) {
            return raw;
        }
    }

    private String newsFacts(List<MarketNewsRow> news) {
        if (news.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int i = 1;
        for (MarketNewsRow n : news) {
            sb.append(i++).append(". ").append(n.getTitle());
            if (n.getSource() != null) {
                sb.append(" (").append(n.getSource()).append(")");
            }
            sb.append("\n");
            if (n.getContent() != null && !n.getContent().isBlank()) {
                sb.append("   ").append(abbreviate(n.getContent().strip(), NEWS_CONTENT_MAX_CHARS)).append("\n");
            }
        }
        return sb.toString();
    }

    private String filingFacts(List<SecFilingRow> filings) {
        StringBuilder sb = new StringBuilder();
        int i = 1;
        for (SecFilingRow f : filings) {
            sb.append(i++).append(". ").append(f.getForm() == null ? "8-K" : f.getForm());
            if (f.getFiledDate() != null) {
                sb.append(" (").append(f.getFiledDate().format(DATE_FMT)).append(" 접수)");
            }
            sb.append(": ").append(SecItemLabels.describe(f.getItems(), f.getEventType())).append("\n");
        }
        return sb.toString();
    }

    private List<MarketQuestionResponse.Source> sources(List<MarketNewsRow> news, List<SecFilingRow> filings) {
        List<MarketQuestionResponse.Source> sources = new ArrayList<>();
        for (MarketNewsRow n : news) {
            if (n.getTitle() == null || n.getTitle().isBlank()) {
                continue;
            }
            sources.add(new MarketQuestionResponse.Source(
                    "NEWS", n.getTitle(), n.getSource(), safeUrl(n.getUrl()),
                    n.getPublishedAt() == null ? null : n.getPublishedAt().format(SOURCE_TIME_FMT)));
        }
        for (SecFilingRow f : filings) {
            String form = f.getForm() == null ? "8-K" : f.getForm();
            sources.add(new MarketQuestionResponse.Source(
                    "FILING", form + " · " + SecItemLabels.describe(f.getItems(), f.getEventType()), "SEC",
                    safeUrl(f.getDocUrl()),
                    f.getFiledDate() == null ? null : f.getFiledDate().toString()));
        }
        return sources;
    }

    /** 화면이 링크로 그대로 쓰므로 http(s) 만 내보낸다 (javascript: 등 차단). */
    static String safeUrl(String url) {
        if (url == null) {
            return null;
        }
        String u = url.trim();
        String lower = u.toLowerCase();
        return lower.startsWith("https://") || lower.startsWith("http://") ? u : null;
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
