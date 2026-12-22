package com.investment.portal.application.dto.qa;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "시황 질문 응답. answer 는 자연어 서술(JSON 아님)이다.")
public record MarketQuestionResponse(

        @Schema(description = "판단된 질문 유형", example = "MAX_DROP_DAY")
        String questionType,

        @Schema(description = "해석된 종목명", example = "애플")
        String stockNm,

        @Schema(description = "자연어 답변")
        String answer,

        @Schema(description = "답변의 근거(기사·공시 최대 2건). 근거 없이 답했으면 빈 목록")
        List<Source> sources,

        @Schema(description = "정보가 모자라 되물을 때만 온다. 다음 질문 요청의 followUp 으로 돌려보낸다")
        MarketQuestionFollowUp followUp
) {

    public MarketQuestionResponse {
        sources = sources == null ? List.of() : sources.stream().distinct().limit(2).toList();
    }

    public MarketQuestionResponse(String questionType, String stockNm, String answer, List<Source> sources) {
        this(questionType, stockNm, answer, sources, null);
    }

    @Schema(description = "답변 근거 한 건")
    public record Source(
            @Schema(description = "NEWS | FILING", example = "NEWS")
            String kind,

            @Schema(description = "제목", example = "Apple shares fall after earnings")
            String title,

            @Schema(description = "출처", example = "Reuters")
            String source,

            @Schema(description = "원문 주소. http(s) 가 아니면 null")
            String url,

            @Schema(description = "발행·접수 시각 (KST, 공시는 날짜만)", example = "2026-12-17 21:30")
            String publishedAt
    ) {}
}
