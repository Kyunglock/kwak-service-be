package com.investment.portal.domain.entity.calendar;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * {@code market_holiday} 한 행. 주말은 들어 있지 않다(평일 휴장·단축 거래일만).
 *
 * @param holidayDt   거래소 기준 세션 날짜. US 세션은 KST 로 이날 밤에 열려 다음날 새벽에 닫힌다.
 * @param sessionType CLOSED / EARLY_CLOSE / LATE_OPEN
 * @param openTime    현지 시각 (단축 거래일만)
 * @param openAtKst   단축 거래일의 실제 개장 시각(KST)
 */
public record MarketHoliday(String market, LocalDate holidayDt, String holidayName, String sessionType,
                            LocalTime openTime, LocalTime closeTime, String note,
                            LocalDateTime openAtKst, LocalDateTime closeAtKst) {

    public static final String CLOSED = "CLOSED";
    public static final String EARLY_CLOSE = "EARLY_CLOSE";
    public static final String LATE_OPEN = "LATE_OPEN";

    public boolean closed() {
        return CLOSED.equals(sessionType);
    }
}
