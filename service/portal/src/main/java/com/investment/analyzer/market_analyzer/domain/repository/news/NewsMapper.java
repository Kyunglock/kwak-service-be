package com.investment.analyzer.market_analyzer.domain.repository.news;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Mapper;

import com.investment.analyzer.market_analyzer.domain.entity.news.MarketSummary;
import com.investment.analyzer.market_analyzer.domain.entity.news.NewsArticle;
import com.investment.portal.application.dto.qa.MarketNewsRow;
import com.investment.portal.application.dto.qa.HoldingCatalystRow;
import com.investment.portal.application.dto.qa.HoldingNewsRow;

@Mapper
public interface NewsMapper {

    List<MarketNewsRow> findArticleBodies(@Param("ids") List<Long> ids);

    List<HoldingNewsRow> findHoldingNews(@Param("userId") String userId,
                                         @Param("portfolioId") Long portfolioId,
                                         @Param("start") LocalDateTime start,
                                         @Param("end") LocalDateTime end);

    /** 보유 종목 호재/악재: 기간과 무관하게 종목별 최신 분석분 (stock_catalyst) */
    List<HoldingCatalystRow> findHoldingCatalysts(@Param("userId") String userId,
                                                  @Param("portfolioId") Long portfolioId);

    /** 기준일(없으면 전체)까지 가장 최근 시황 요약 1건 (주말/휴장일에는 지난 거래일 요약) */
    Optional<MarketSummary> findLatestSummary(@Param("asOf") LocalDate asOf);

    /** 저장된 종목 요약과 생성에 사용한 기사 1~2건. content에는 공통 요약이 들어간다. */
    List<MarketNewsRow> findDailySummary(@Param("ticker") String ticker, @Param("date") LocalDate date);

    /** summary_dt 전날 00:00 ~ 당일 24:00(미포함) 발행 기사, 최신순 최대 5건 */
    List<NewsArticle> findArticlesForBriefing(LocalDate summaryDt);

    /**
     * 대상일 전후에서 keywords 중 하나라도 title/content 에 포함된 기사를 최대 5건,
     * 장 마감 시각(closeAt, KST)에 가까운 순으로.
     *
     * <p>published_at 은 KST 로 저장된다. 미국 종목의 대상일은 미국 거래일이라
     * 장 마감 직후 기사가 KST "다음날 새벽"에 찍히므로 대상일+1일까지 포함한다.
     */
    List<MarketNewsRow> findByDateAndKeyword(@Param("date") LocalDate date,
                                             @Param("closeAt") LocalDateTime closeAt,
                                             @Param("keywords") List<String> keywords);

    /**
     * 종목과 연결된 기사(collector 가 Finnhub 수집 때 {@code news_article_ticker} 에 남긴 것)를
     * {@link #findByDateAndKeyword} 와 같은 기간·정렬로 최대 limit 건.
     *
     * <p>종목명 LIKE 보다 정확하다 — 제목에 회사 이름이 없는 기사도 잡히고, 이름이 겹치는
     * 다른 회사 기사는 빠진다.
     */
    List<MarketNewsRow> findRecentByTicker(@Param("ticker") String ticker,
                                           @Param("start") LocalDate start,
                                           @Param("end") LocalDate end,
                                           @Param("limit") int limit);

    List<MarketNewsRow> findByDateAndTicker(@Param("date") LocalDate date,
                                            @Param("closeAt") LocalDateTime closeAt,
                                            @Param("ticker") String ticker,
                                            @Param("limit") int limit);
}
