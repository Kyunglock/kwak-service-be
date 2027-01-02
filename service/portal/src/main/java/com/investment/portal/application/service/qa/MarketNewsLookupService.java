package com.investment.portal.application.service.qa;

import com.investment.analyzer.market_analyzer.domain.repository.news.NewsMapper;
import com.investment.portal.application.dto.qa.MarketNewsRow;
import com.investment.portal.application.dto.qa.SecFilingRow;
import com.investment.portal.domain.repository.filing.SecFilingMapper;
import com.investment.portal.domain.repository.stock.StockResolveMapper;
import kwak.common.collector.CollectorGatewayClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 특정 종목·날짜의 뉴스와 공시를 찾는다.
 *
 * <p>뉴스는 종목 연결 기사(collector 의 Finnhub 수집) → DB 키워드 매칭 → collector
 * 온디맨드 크롤링 순. 어디서도 못 찾아도 예외를 던지지 않고 빈 목록을 돌려준다 —
 * 뉴스가 없어도 가격 사실 답변은 계속돼야 한다(MarketAnswerPrompt가 이 경우를 처리).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MarketNewsLookupService {

    private static final Pattern KR_TICKER = Pattern.compile("^\\d{6}\\.(KS|KQ|KX)$");

    /** 종목 연결 기사는 키워드 매칭(5건)보다 정확해서 조금 넉넉히 받는다. */
    static final int LINKED_NEWS_LIMIT = 8;

    /** 최근 소식 검색에서 받는 건수. 서술 프롬프트에 그대로 들어가므로 많이 받지 않는다. */
    static final int SEARCH_LIMIT = 8;

    private final NewsMapper newsMapper;
    private final CollectorGatewayClient collectorGatewayClient;
    private final StockResolveMapper stockResolveMapper;
    private final SecFilingMapper secFilingMapper;

    /** 요약에 쓰인 기사만 다시 조회한다. 본문이 없으면 기존 요약을 유지한다. */
    List<MarketNewsRow> articleBodies(List<Long> ids) {
        var keys = ids.stream().filter(java.util.Objects::nonNull).distinct().limit(SEARCH_LIMIT).toList();
        if (keys.isEmpty()) return List.of();
        try {
            return newsMapper.findArticleBodies(keys);
        } catch (org.springframework.dao.DataAccessException e) {
            log.warn("기사 본문 조회 실패. 저장된 요약 사용 ({})", e.getClass().getSimpleName());
            return List.of();
        }
    }

    public List<MarketNewsRow> findDailySummary(String stockCd, LocalDate date) {
        if (KR_TICKER.matcher(stockCd).matches()) {
            return List.of();
        }
        try {
            return newsMapper.findDailySummary(stockCd, date);
        } catch (org.springframework.dao.DataAccessException e) {
            // collector 최초 실행 전에는 테이블이 없을 수 있다.
            log.warn("[MarketQuestion] 종목 요약 조회 실패 ({}, {}): {}", stockCd, date, e.getMessage());
            return List.of();
        }
    }

    public List<MarketNewsRow> findNewsForDate(String stockCd, String stockNm, LocalDate date) {
        List<MarketNewsRow> linked = findLinkedNews(stockCd, date);
        if (!linked.isEmpty()) {
            return linked;
        }

        String koreanName = stockResolveMapper.findKoreanNameByTicker(stockCd).orElse(null);
        List<String> keywords = NewsKeywords.build(stockNm, stockCd, koreanName);

        if (!keywords.isEmpty()) {
            List<MarketNewsRow> dbHits = newsMapper.findByDateAndKeyword(date, closeAtKst(stockCd, date), keywords);
            if (!dbHits.isEmpty()) {
                return dbHits;
            }
        }

        try {
            CollectorGatewayClient.CrawlResult result =
                    collectorGatewayClient.crawlOnDemand(NewsKeywords.shortName(stockNm), stockCd, date);
            if (!result.found()) {
                return List.of();
            }
            return result.articles().stream()
                    .map(a -> MarketNewsRow.builder()
                            .title(a.title())
                            .content(a.snippet())
                            .source(a.source())
                            .url(a.url())
                            .publishedAt(parsePublishedAt(a.publishedAt()))
                            .build())
                    .toList();
        } catch (Exception e) {
            // collector 장애(타임아웃 포함)가 가격 답변까지 막으면 안 된다.
            log.warn("[MarketQuestion] 온디맨드 크롤링 실패 ({}, {}): {}", stockNm, date, e.getMessage());
            return List.of();
        }
    }

    /**
     * 종목의 그날 8-K 공시. 한국 종목은 SEC 에 공시하지 않으므로 빈 목록.
     * 조회가 실패해도(테이블이 아직 없는 환경 등) 빈 목록 — 공시가 없다고 답변이 막히면 안 된다.
     */
    public List<SecFilingRow> findFilingsForDate(String stockCd, LocalDate date) {
        if (KR_TICKER.matcher(stockCd).matches()) {
            return List.of();
        }
        try {
            return secFilingMapper.findByTickerAndDate(stockCd, date);
        } catch (Exception e) {
            log.warn("[MarketQuestion] 공시 조회 실패 ({}, {}): {}", stockCd, date, e.getMessage());
            return List.of();
        }
    }

    /**
     * 기간 안의 종목 기사·공시를 collector 검색으로 찾는다 — 종목·기간으로 거른 뒤 질문과 가까운 순.
     * 한국 종목은 수집 대상이 아니라 빈 목록. 검색이 꺼졌거나 실패해도 빈 목록 — 호출부가 대비 경로로 간다.
     */
    public List<CollectorGatewayClient.SearchHit> searchStockNews(
            String stockCd, String question, LocalDate from, LocalDate to) {
        if (KR_TICKER.matcher(stockCd).matches()) {
            return List.of();
        }
        try {
            List<CollectorGatewayClient.SearchHit> hits = collectorGatewayClient.search(
                    new CollectorGatewayClient.SearchRequest(
                            question, List.of(), List.of(stockCd), from, to, List.of(), SEARCH_LIMIT));
            return hits.stream().filter(h -> h.title() != null && !h.title().isBlank()).toList();
        } catch (Exception e) {
            log.warn("[MarketQuestion] 뉴스·공시 검색 실패 ({}, {}~{}): {}", stockCd, from, to, e.getMessage());
            return List.of();
        }
    }

    /** Finnhub 은 미국 종목만 수집하므로 한국 종목은 건너뛴다. */
    List<MarketNewsRow> recentArticles(String ticker, LocalDate start, LocalDate end) {
        try {
            return newsMapper.findRecentByTicker(ticker, start, end, SEARCH_LIMIT);
        } catch (org.springframework.dao.DataAccessException e) {
            log.warn("종목 기사 기간 조회 실패 ({})", ticker, e);
            return List.of();
        }
    }

    private List<MarketNewsRow> findLinkedNews(String stockCd, LocalDate date) {
        if (KR_TICKER.matcher(stockCd).matches()) {
            return List.of();
        }
        try {
            return newsMapper.findByDateAndTicker(date, closeAtKst(stockCd, date), stockCd, LINKED_NEWS_LIMIT);
        } catch (Exception e) {
            log.warn("[MarketQuestion] 종목 연결 기사 조회 실패 ({}, {}): {}", stockCd, date, e.getMessage());
            return List.of();
        }
    }

    /** 해당 거래일 장 마감 시각(KST). 국내는 당일 15:30, 미국은 16:00 ET = 다음날 05:00(서머타임)~06:00 KST. */
    static LocalDateTime closeAtKst(String stockCd, LocalDate date) {
        return KR_TICKER.matcher(stockCd).matches()
                ? date.atTime(15, 30)
                : date.plusDays(1).atTime(5, 0);
    }

    /** collector 가 주는 ISO-8601(UTC, "...Z") 문자열을 화면 표시용으로만 느슨하게 변환.
     * 이 값은 이후 로직에서 날짜 비교에 쓰이지 않는다 — 대상일은 이미 확정돼 있다. */
    private LocalDateTime parsePublishedAt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(raw.replace("Z", ""));
        } catch (Exception e) {
            return null;
        }
    }
}
