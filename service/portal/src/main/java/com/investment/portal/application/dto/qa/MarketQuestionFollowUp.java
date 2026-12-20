package com.investment.portal.application.dto.qa;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * 되묻기 문맥. 서버가 정보가 모자라 되물을 때 응답에 싣고, 클라이언트는 다음 한 번의 질문에
 * 그대로 돌려보낸다. 서버는 상태를 저장하지 않는다 — 앞 질문을 기억하는 건 클라이언트 몫이다.
 *
 * <p>클라이언트가 값을 바꿔 보내도 사용자가 직접 입력한 것과 다를 바 없다(종목·기간 칸일 뿐이다).
 */
@Schema(description = "되묻기 문맥. 응답에 오면 다음 질문 요청에 그대로 돌려보낸다")
public record MarketQuestionFollowUp(

        @Schema(description = "무엇을 묻고 있는지: DATE | STOCK | PERIOD (요청에서는 무시)", example = "DATE")
        @Size(max = 20)
        String awaiting,

        @Schema(description = "앞 질문의 유형", example = "DAY_NEWS")
        @Size(max = 40)
        String questionType,

        @Schema(description = "앞 질문의 종목 표기", example = "애플")
        @Size(max = 100)
        String stockName,

        @Schema(description = "앞 질문의 기간·날짜 표현", example = "요즘")
        @Size(max = 100)
        String periodHint
) {
    public static final String AWAITING_DATE = "DATE";
    public static final String AWAITING_STOCK = "STOCK";
    public static final String AWAITING_PERIOD = "PERIOD";
}
