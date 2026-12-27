package com.investment.portal.application.dto.qa;

import java.time.LocalDate;

/** stock_catalyst 한 행 + 보유 종목 이름. catalystType 은 POSITIVE(호재)/NEGATIVE(악재). */
public record HoldingCatalystRow(String ticker, String name, String catalystType, String title,
                                 String detail, Integer impact, LocalDate baseDt) {}
