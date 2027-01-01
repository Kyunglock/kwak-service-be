package com.investment.portal.domain.repository.calendar;

import com.investment.portal.domain.entity.calendar.MarketEvent;
import com.investment.portal.domain.entity.calendar.MarketHoliday;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/** 증시 휴장일({@code market_holiday})과 주요 발표 일정({@code market_event}) 조회. 날짜는 모두 KST. */
@Mapper
public interface MarketCalendarMapper {

    /** 기간(양 끝 포함)의 휴장·단축 거래일, 날짜 순. markets 가 비면 전 시장. */
    List<MarketHoliday> findHolidays(@Param("markets") Collection<String> markets,
                                     @Param("start") LocalDate start,
                                     @Param("end") LocalDate end);

    /**
     * 기간(양 끝 포함)의 발표 일정, 날짜·시각 순. markets·eventTypes 가 비면 거르지 않는다.
     * 시각이 없는 일정은 그날 맨 뒤에 둔다.
     */
    List<MarketEvent> findEvents(@Param("markets") Collection<String> markets,
                                 @Param("eventTypes") Collection<String> eventTypes,
                                 @Param("start") LocalDate start,
                                 @Param("end") LocalDate end,
                                 @Param("minImportance") int minImportance,
                                 @Param("limit") int limit);

    /** 포트폴리오에 남아 있는 보유 종목의 시장(KR/US). 한국 종목은 6자리 코드(.KS/.KQ/.KX 접미사 포함)다. */
    List<String> findHoldingMarkets(@Param("userId") String userId, @Param("portfolioId") Long portfolioId);
}
