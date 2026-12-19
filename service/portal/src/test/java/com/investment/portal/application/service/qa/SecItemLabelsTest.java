package com.investment.portal.application.service.qa;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SecItemLabelsTest {

    @Test
    void 항목_번호를_한국어_이름으로_바꾼다() {
        assertThat(SecItemLabels.describe("2.02,9.01", "EARNINGS")).isEqualTo("실적 발표, 재무제표·첨부 문서");
        assertThat(SecItemLabels.describe(" 5.02 , 9.01 ", "MANAGEMENT")).isEqualTo("임원·이사 선임·퇴임, 재무제표·첨부 문서");
    }

    @Test
    void 아는_항목이_없으면_사건_유형_이름() {
        assertThat(SecItemLabels.describe(null, "MNA")).isEqualTo("인수합병·지배권 변동");
        assertThat(SecItemLabels.describe("99.99", "RISK")).isEqualTo("위험 신호");
    }

    @Test
    void 아무것도_모르면_기타() {
        assertThat(SecItemLabels.describe("", null)).isEqualTo("기타");
        assertThat(SecItemLabels.describe(null, "OTHER")).isEqualTo("기타");
    }
}
