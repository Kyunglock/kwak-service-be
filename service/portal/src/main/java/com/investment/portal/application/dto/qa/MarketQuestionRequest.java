package com.investment.portal.application.dto.qa;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "시황 질문 요청")
public record MarketQuestionRequest(

        @Schema(description = "사용자가 입력한 질문", example = "올해 애플 가장 많이 하락했던 날 무슨 일이 있었는지 알려줘",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "질문 내용은 필수입니다")
        @Size(max = 500, message = "질문은 500자를 넘을 수 없습니다")
        String text,

        @Schema(description = "앞 응답에 followUp 이 왔으면 그대로 돌려보낸다. 짧은 답(\"어제\")을 앞 질문과 이어 처리한다")
        @Valid
        MarketQuestionFollowUp followUp,

        @Schema(description = "보유 종목 24시간 뉴스 명령일 때만 선택한 포트폴리오 ID")
        @jakarta.validation.constraints.Positive Long holdingsNewsPortfolioId,

        @Schema(description = "규칙으로 구분되지 않은 입력의 선택 정보")
        @Valid CommandContext commandContext,
        boolean detailedNews,
        @Size(max=40) String holdingTicker
) {
    public MarketQuestionRequest(String text, MarketQuestionFollowUp followUp, Long holdingsNewsPortfolioId,
                                 CommandContext commandContext) {
        this(text, followUp, holdingsNewsPortfolioId, commandContext, false, null);
    }

    public boolean wantsDetails() {
        return detailedNews || text.matches("(?s).*(자세|상세|구체적|심층|깊게).*");
    }

    public record CommandContext(@jakarta.validation.constraints.Positive Long portfolioId,
                                 @Size(max = 20) String stockCd) {}

    public MarketQuestionRequest(String text, MarketQuestionFollowUp followUp, Long holdingsNewsPortfolioId) {
        this(text, followUp, holdingsNewsPortfolioId, null);
    }

    public MarketQuestionRequest(String text, MarketQuestionFollowUp followUp) {
        this(text, followUp, null);
    }

    public MarketQuestionRequest(String text) {
        this(text, null);
    }
}
