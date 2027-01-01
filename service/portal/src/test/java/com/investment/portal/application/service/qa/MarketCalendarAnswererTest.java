package com.investment.portal.application.service.qa;

import com.investment.portal.application.service.calendar.CalendarFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

class MarketCalendarAnswererTest {

    private TimeZone original;

    @BeforeEach
    void serverInUtc() {
        original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @AfterEach
    void restore() {
        TimeZone.setDefault(original);
    }

    private static String ask(String kstNow, String question) {
        var res = new MarketCalendarAnswerer(CalendarFixture.service(kstNow)).answer(question, null);
        assertThat(res.questionType()).isEqualTo("MARKET_CALENDAR");
        return res.answer();
    }

    @Test
    void 일정_질문을_알아본다() {
        assertThat(MarketCalendarAnswerer.matches("오늘 한국장 열려?")).isTrue();
        assertThat(MarketCalendarAnswerer.matches("내일 미국장 해?")).isTrue();
        assertThat(MarketCalendarAnswerer.matches("다음 FOMC 언제야?")).isTrue();
        assertThat(MarketCalendarAnswerer.matches("이번 주 주요 일정")).isTrue();
        assertThat(MarketCalendarAnswerer.matches("추석에 국장 쉬어?")).isTrue();
        assertThat(MarketCalendarAnswerer.matches("미국 CPI 발표 언제?")).isTrue();
        assertThat(MarketCalendarAnswerer.matches("오늘 장 열려?")).isTrue();
        assertThat(MarketCalendarAnswerer.matches("올해 휴장일 알려줘")).isTrue();
    }

    @Test
    void 시황_종목_질문은_일정으로_보지_않는다() {
        assertThat(MarketCalendarAnswerer.matches("오늘 미장 어땠어?")).isFalse();
        assertThat(MarketCalendarAnswerer.matches("미국 증시 오늘 요약해줘")).isFalse();
        assertThat(MarketCalendarAnswerer.matches("애플 어제 무슨 일 있었어?")).isFalse();
        assertThat(MarketCalendarAnswerer.matches("테슬라 올해 수익률 얼마야?")).isFalse();
        assertThat(MarketCalendarAnswerer.matches("엔비디아 계속 성장해?")).isFalse();
        assertThat(MarketCalendarAnswerer.matches("애플 실적 발표 일정")).isFalse();
        assertThat(MarketCalendarAnswerer.matches("CPI 결과 어땠어?")).isFalse();
    }

    @Test
    void 휴장일에는_이유와_다음_개장일을_답한다() {
        String answer = ask("2027-01-01T09:00", "오늘 한국장 열려?");
        assertThat(answer).contains("오늘(1월 1일 금)은 신정으로 한국장이 휴장이에요.")
                .contains("1월 4일(월) 10:00에 개장해요(새해 첫 거래일 지연 개장).")
                .doesNotContain("미국장");
    }

    @Test
    void KST_새벽에는_어젯밤_시작한_미국_세션도_알려준다() {
        // 2026-12-31(목) 미국 세션: KST 12/31 23:30 ~ 1/1 06:00
        String answer = ask("2027-01-01T01:30", "오늘 미국장 열려?");
        assertThat(answer).contains("어젯밤 시작한 미국장(12월 31일(목) 세션)이 진행 중이고 06:00에 마감해요.")
                .contains("신정으로 미국장이 휴장이에요.")
                .contains("1월 4일(월) 23:30에 개장해요.")
                .as("'미국장'에 든 '국장'을 한국장으로 읽지 않는다").doesNotContain("한국장");
    }

    @Test
    void KST_새벽에_끝난_세션은_진행중이_아니다() {
        String answer = ask("2027-01-05T05:30", "오늘 미국장 열려?");
        // 1/4(월) 세션은 1/5 06:00 마감 — 아직 진행 중
        assertThat(answer).contains("진행 중");
        String later = ask("2027-01-06T00:10", "오늘 미국장 열려?");
        // 1/5(화) 세션은 1/5 23:30 ~ 1/6 06:00 — 진행 중
        assertThat(later).contains("1월 5일(화) 세션").contains("오늘(1월 6일 수) 미국장은 23:30~다음날 06:00(한국 시간)에 열려요.");
    }

    @Test
    void 개장일에는_거래_시간을_KST로_답한다() {
        String answer = ask("2027-01-05T09:00", "오늘 장 열려?");
        assertThat(answer).contains("오늘(1월 5일 화) 한국장은 09:00~15:30(한국 시간)에 열려요.")
                .contains("오늘(1월 5일 화) 미국장은 23:30~다음날 06:00(한국 시간)에 열려요.")
                .doesNotContain("진행 중");
    }

    @Test
    void 주말은_휴장이다() {
        assertThat(ask("2027-01-01T09:00", "내일 한국장 열려?"))
                .contains("내일(1월 2일 토)은 토요일이라 한국장이 열리지 않아요.")
                .contains("1월 4일(월) 10:00에 개장해요");
    }

    @Test
    void 단축_거래일은_바뀐_시간을_답한다() {
        assertThat(ask("2027-11-20T09:00", "11월 26일 미국장 열려?"))
                .contains("추수감사절 다음 날 조기 폐장일이에요. 23:30~다음날 03:00(한국 시간)에 열려요.");
        assertThat(ask("2027-01-01T09:00", "1월 4일 국장 몇 시에 열어?"))
                .contains("새해 첫 거래일 지연 개장일이에요. 10:00~15:30(한국 시간)에 열려요.");
    }

    @Test
    void 휴일_이름으로_물으면_그_휴장일을_모두_답한다() {
        assertThat(ask("2027-01-01T09:00", "추석에 국장 쉬어?"))
                .contains("9월 14일(화) 한국장 휴장 — 추석 연휴")
                .contains("9월 15일(수) 한국장 휴장 — 추석")
                .contains("9월 16일(목) 한국장 휴장 — 추석 연휴")
                .contains("한국장 다음 개장: 9월 17일(금) 09:00");
        assertThat(ask("2027-01-01T09:00", "추석에 미장 쉬어?")).contains("추석에도 미국장은 휴장하지 않아요.");
    }

    @Test
    void 다음_발표_일정을_답한다() {
        assertThat(ask("2027-01-01T09:00", "다음 FOMC 언제야?")).contains("다음 FOMC 금리 결정: 1월 28일(목) 04:00");
        assertThat(ask("2027-01-01T09:00", "미국 CPI 발표 언제?"))
                .contains("다음 미국 소비자물가지수(CPI): 1월 13일(수) 22:30 (2026년 12월분)");
        assertThat(ask("2027-01-01T09:00", "금통위 언제 열려?")).contains("1월 14일(목) 시각 미정");
    }

    @Test
    void 오늘_발표가_이미_지났으면_다음_것을_답한다() {
        assertThat(ask("2027-01-13T23:00", "미국 CPI 언제?")).contains("2월 10일(수) 22:30");
        assertThat(ask("2027-01-13T20:00", "미국 CPI 언제?")).contains("1월 13일(수) 22:30");
    }

    @Test
    void 기간_일정은_휴장일과_중요한_발표를_날짜순으로_보여준다() {
        String answer = ask("2027-01-11T09:00", "이번 주 주요 일정");
        assertThat(answer).startsWith("1월 11일(월)~1월 17일(일) 주요 일정이에요(한국 시간).")
                .contains("1월 13일(수) 08:00 한국 고용동향 (12월 및 연간) (2026년 12월분)")
                .contains("1월 13일(수) 22:30 미국 소비자물가지수(CPI) (2026년 12월분)")
                .contains("1월 14일(목) 시각 미정 한국은행 금통위 기준금리 결정")
                .doesNotContain("동시만기");   // 중요도 1
        assertThat(answer.indexOf("08:00")).isLessThan(answer.indexOf("22:30"));

        assertThat(ask("2027-01-11T09:00", "다음 주 미국 일정"))
                .contains("1월 18일(월) 미국장 휴장 — 마틴 루서 킹 데이")
                .doesNotContain("한국장");
    }

    @Test
    void 휴장일_목록() {
        assertThat(ask("2027-01-01T09:00", "다음 휴장일 언제야?"))
                .startsWith("다가오는 휴장·단축 거래일이에요.")
                .contains("1월 1일(금) 한국장 휴장 — 신정")
                .contains("1월 4일(월) 한국장 지연 개장 — 새해 첫 거래일, 10:00~15:30(한국 시간)");
    }

    @Test
    void 등록되지_않은_해는_주말만_반영했다고_알린다() {
        assertThat(ask("2028-03-06T09:00", "오늘 한국장 열려?")).contains("2028년 한국장 휴장일 정보가 아직 없어");
    }

    @Test
    void 조사를_받침에_맞춘다() {
        assertThat(MarketCalendarAnswerer.roJosa("신정")).isEqualTo("으로");
        assertThat(MarketCalendarAnswerer.roJosa("크리스마스")).isEqualTo("로");
        assertThat(MarketCalendarAnswerer.roJosa("설날")).isEqualTo("로");
    }
}
