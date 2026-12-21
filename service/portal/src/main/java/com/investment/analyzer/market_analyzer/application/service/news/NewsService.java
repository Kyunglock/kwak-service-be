package com.investment.analyzer.market_analyzer.application.service.news;

import com.investment.analyzer.market_analyzer.application.dto.news.MarketBriefingResponse;

import java.time.LocalDate;

public interface NewsService {

    /** 최근 시황 브리핑. 요약이 아예 없으면 null (컨트롤러가 data:null로 응답). */
    MarketBriefingResponse getMarketBriefing();

    /** 한국 시간 기준 해당 발행일까지의 최신 요약. 없으면 null. */
    MarketBriefingResponse getMarketBriefing(LocalDate asOf);
}
