package com.investment.portal.application.dto.qa;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * 시황 질의응답용 SEC 8-K 공시 한 줄.
 *
 * <p>{@code sec_filing} 은 collector 가 채운다(사건 유형은 8-K 항목 번호로 collector 가
 * 붙인 값). 본문은 수천~수만 자의 법률 문서라 여기서는 읽지 않는다.
 */
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SecFilingRow {
    private String    accessionNo;
    private String    form;       // 8-K | 8-K/A
    private String    items;      // "2.02,9.01"
    private String    eventType;  // EARNINGS, MNA ...
    private LocalDate filedDate;  // 접수일 (미 동부 기준 날짜)
    private String    docUrl;
}
