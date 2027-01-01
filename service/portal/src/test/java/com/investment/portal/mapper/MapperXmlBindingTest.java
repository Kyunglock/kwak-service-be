package com.investment.portal.mapper;

import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.Resource;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * DB 연결 없이도 MyBatis 가 매퍼 XML을 파싱하고 인터페이스에 바인딩할 수 있는지만
 * 확인한다. XML `<select id="...">` 오타나 resultType FQN 오류는 컴파일 시점에는
 * 안 걸리고 Spring 컨텍스트 기동 시점에야 BindingException 으로 드러난다 —
 * 이 환경(Docker 없음)은 실제 MySQL 로 전체 컨텍스트를 띄울 수 없어, 그 구간만
 * 따로 잘라서 검증한다.
 *
 * <p>application.yml 의 mapper-locations(classpath*:mapper/**{@literal /}*.xml)와
 * 동일한 패턴으로 XML을 전부 로드한다.
 */
class MapperXmlBindingTest {

    @Test
    void 전체_매퍼_XML이_예외_없이_파싱된다() throws Exception {
        DataSource dummyDataSource = mock(DataSource.class);

        SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
        factoryBean.setDataSource(dummyDataSource);
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Resource[] mapperLocations = resolver.getResources("classpath*:mapper/**/*.xml");
        assertThat(mapperLocations).isNotEmpty();
        factoryBean.setMapperLocations(mapperLocations);
        factoryBean.setTypeAliasesPackage("com.investment");

        SqlSessionFactory factory = factoryBean.getObject();
        assertThat(factory).isNotNull();
    }

    @Test
    void 이번에_추가한_쿼리_id가_실제로_등록돼_있다() throws Exception {
        DataSource dummyDataSource = mock(DataSource.class);
        SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
        factoryBean.setDataSource(dummyDataSource);
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        factoryBean.setMapperLocations(resolver.getResources("classpath*:mapper/**/*.xml"));
        factoryBean.setTypeAliasesPackage("com.investment");

        Configuration config = factoryBean.getObject().getConfiguration();

        Set<String> statementIds = config.getMappedStatementNames().stream()
                .filter(n -> !n.contains("!selectKey"))
                .collect(Collectors.toSet());

        assertThat(statementIds)
                .contains(
                        "com.investment.portal.domain.repository.stock.StockPriceHistoryMapper.findMaxChangeDay",
                        "com.investment.portal.domain.repository.stock.StockPriceHistoryMapper.findClosestOnOrAfter",
                        "com.investment.portal.domain.repository.stock.StockPriceHistoryMapper.findClosestOnOrBefore",
                        "com.investment.portal.domain.repository.stock.StockPriceHistoryMapper.findPeriodHighDay",
                        "com.investment.portal.domain.repository.stock.StockPriceHistoryMapper.findPeriodLowDay",
                        "com.investment.analyzer.market_analyzer.domain.repository.news.NewsMapper.findByDateAndKeyword",
                        "com.investment.analyzer.market_analyzer.domain.repository.news.NewsMapper.findByDateAndTicker",
                        "com.investment.portal.domain.repository.filing.SecFilingMapper.findByTickerAndDate",
                        "com.investment.portal.domain.repository.stock.StockResolveMapper.findKoreanNameByTicker",
                        "com.investment.portal.domain.repository.calendar.MarketCalendarMapper.findHolidays",
                        "com.investment.portal.domain.repository.calendar.MarketCalendarMapper.findEvents",
                        "com.investment.portal.domain.repository.calendar.MarketCalendarMapper.findHoldingMarkets");
    }

    /**
     * news_article 에는 시장 기사와 종목 기사(collector 의 Finnhub 수집)가 함께 쌓인다.
     * 브리핑 조회에서 이 조건이 빠지면 오류 없이 "관련 기사"만 조용히 종목 기사로 바뀐다.
     */
    @Test
    void 브리핑은_기준일까지만_조회하고_시장_기사만_고른다() throws Exception {
        SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
        factoryBean.setDataSource(mock(DataSource.class));
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        factoryBean.setMapperLocations(resolver.getResources("classpath*:mapper/**/*.xml"));
        factoryBean.setTypeAliasesPackage("com.investment");
        Configuration config = factoryBean.getObject().getConfiguration();
        String ns = "com.investment.analyzer.market_analyzer.domain.repository.news.NewsMapper.";

        var summary = config.getMappedStatement(ns + "findLatestSummary");
        assertThat(summary.getBoundSql(Map.of("asOf", LocalDate.of(2026, 12, 12))).getSql())
                .contains("summary_dt <= ?", "ORDER BY summary_dt DESC", "LIMIT 1");
        assertThat(summary.getBoundSql(java.util.Collections.singletonMap("asOf", null)).getSql())
                .doesNotContain("summary_dt <=");

        String holdings = config.getMappedStatement(ns + "findHoldingNews")
                .getBoundSql(Map.of("userId", "demo", "portfolioId", 1L,
                        "start", LocalDateTime.now().minusDays(1), "end", LocalDateTime.now())).getSql();
        assertThat(holdings).contains("p.user_id = ?", "p.portfolio_id = ?", "pi.hold_qty > 0",
                "t.ticker = h.ticker COLLATE utf8mb4_0900_ai_ci",
                "a.published_at >= ?", "a.published_at < ?", "r.rn <= 2");

        String catalysts = config.getMappedStatement(ns + "findHoldingCatalysts")
                .getBoundSql(Map.of("userId", "demo", "portfolioId", 1L)).getSql();
        assertThat(catalysts).contains("p.user_id = ?", "pi.hold_qty > 0",
                "s.ticker = h.ticker COLLATE utf8mb4_0900_ai_ci",
                "c.ticker = x.ticker COLLATE utf8mb4_general_ci",
                "x.base_dt = x.latest_dt");
        assertThat(catalysts).doesNotContain("s.base_dt >=", "period_");

        String dailySql = config.getMappedStatement(ns + "findDailySummary")
                .getBoundSql(Map.of("date", LocalDate.of(2026, 12, 12), "ticker", "AAPL")).getSql();
        assertThat(dailySql).contains("s.summary_dt = ?", "s.ticker = ?", "s.summary IS NOT NULL");

        String briefingSql = config.getMappedStatement(ns + "findArticlesForBriefing")
                .getBoundSql(LocalDate.of(2026, 12, 12)).getSql();
        assertThat(briefingSql).contains("provider IS NULL");

        // 종목·날짜 뉴스 검색은 종목 기사가 필요하다 — 같은 조건을 걸면 안 된다.
        String keywordSql = config.getMappedStatement(ns + "findByDateAndKeyword")
                .getBoundSql(Map.of(
                        "date", LocalDate.of(2026, 12, 12),
                        "closeAt", LocalDateTime.of(2026, 12, 13, 5, 0),
                        "keywords", List.of("Apple")))
                .getSql();
        assertThat(keywordSql).doesNotContain("provider");

        String tickerSql = config.getMappedStatement(ns + "findByDateAndTicker")
                .getBoundSql(Map.of(
                        "date", LocalDate.of(2026, 12, 12),
                        "closeAt", LocalDateTime.of(2026, 12, 13, 5, 0),
                        "ticker", "AAPL",
                        "limit", 8))
                .getSql();
        assertThat(tickerSql).contains("news_article_ticker").doesNotContain("provider");
    }
}
