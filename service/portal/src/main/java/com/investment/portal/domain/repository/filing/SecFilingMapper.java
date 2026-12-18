package com.investment.portal.domain.repository.filing;

import com.investment.portal.application.dto.qa.SecFilingRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

/**
 * collector 가 쌓는 SEC 8-K 공시({@code sec_filing}) 조회.
 *
 * <p>공시는 회사(CIK) 단위로 저장되고 종목과는 {@code tbl_companies.cik} 로 이어진다 —
 * GOOGL·GOOG 처럼 티커가 달라도 같은 회사면 같은 공시를 본다.
 */
@Mapper
public interface SecFilingMapper {

    /** 종목의 그날(미 동부 기준 접수일) 8-K 공시, 접수 순. */
    List<SecFilingRow> findByTickerAndDate(@Param("ticker") String ticker,
                                           @Param("date") LocalDate date);
}
