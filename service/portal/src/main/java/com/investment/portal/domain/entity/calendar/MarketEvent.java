package com.investment.portal.domain.entity.calendar;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * {@code market_event} 한 행. 날짜·시각은 이미 KST 라서 그대로 보여 준다.
 *
 * @param eventTime  KST 시각. 발표 시각이 정해지지 않았으면 null
 * @param refPeriod  대상 기간(2027-01, 2027Q1)
 * @param importance 1~3
 */
public record MarketEvent(Long id, String market, LocalDate eventDt, LocalTime eventTime, String eventType,
                          String title, String refPeriod, Integer importance, String note) {}
