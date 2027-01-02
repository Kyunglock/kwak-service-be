package com.investment.portal.application.service.portfolio;

import com.investment.portal.application.dto.portfolio.item.PortfolioPositionDto;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class DomesticClosingPricesTest {
    @Test void skipsIntradayAndMissingQuotesAcrossHoliday() throws Exception {
        var result = DomesticClosingPrices.parse("""
                [{"localTradedAt":"2027-01-04","closePrice":"180,000"},
                 {"localTradedAt":"2026-12-31","closePrice":"0"},
                 {"localTradedAt":"2026-12-29","closePrice":"180,400"},
                 {"localTradedAt":"2026-12-30","closePrice":"176,500"}]
                """, LocalDate.parse("2027-01-03")).orElseThrow();
        assertThat(result.date()).isEqualTo(LocalDate.parse("2026-12-30"));
        assertThat(result.priorDate()).isEqualTo(LocalDate.parse("2026-12-29"));
        assertThat(result.priorClose()).isEqualByComparingTo("180400");
        assertThat(result.price()).isEqualByComparingTo("176500");
    }

    @Test void fillsBothKoreanCodeFormatsAndLeavesUsUntouched() {
        var prices = new DomesticClosingPrices() {
            @Override Optional<Close> fetch(String code, LocalDate cutoff) {
                return code.equals("005930") ? Optional.of(new Close(cutoff, BigDecimal.TEN, null, null)) : Optional.empty();
            }
        };
        var row = PortfolioPositionDto.builder().stockCd("005930").build();
        var result = prices.complete(List.of(row, row.toBuilder().stockCd("005930.KS").build(),
                row.toBuilder().stockCd("AAPL").build()));
        assertThat(result).extracting(PortfolioPositionDto::getClosePrice)
                .containsExactly(BigDecimal.TEN, BigDecimal.TEN, null);
    }
}
