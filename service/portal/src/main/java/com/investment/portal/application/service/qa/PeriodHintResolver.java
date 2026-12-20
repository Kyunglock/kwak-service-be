package com.investment.portal.application.service.qa;

import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAdjusters;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "올해", "최근 3개월" 같은 자유 표현을 날짜 범위로 바꾼다.
 *
 * <p>LLM은 원문 표현을 그대로 옮기기만 하고(QuestionIntentExtractionPrompt), 실제
 * 날짜 산술은 여기서 결정적으로 한다 — 로컬 LLM에게 날짜 계산을 맡기지 않는다는
 * TradeExtractionPrompt 의 원칙을 그대로 잇는다.
 */
@Component
public class PeriodHintResolver {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private static final Pattern YEARS = Pattern.compile("최근\\s*(\\d+)\\s*년");
    private static final Pattern MONTHS = Pattern.compile("최근\\s*(\\d+)\\s*개월");
    private static final Pattern DAYS = Pattern.compile("최근\\s*(\\d+)\\s*일");

    // ── 하루 표현 (DAY_NEWS) ──
    private static final Pattern FULL_DATE =
            Pattern.compile("(\\d{4})\\s*[-./년]\\s*(\\d{1,2})\\s*[-./월]\\s*(\\d{1,2})");
    private static final Pattern MONTH_DAY = Pattern.compile("(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일");
    private static final Pattern SLASH_DATE = Pattern.compile("(?<![\\d/])(\\d{1,2})\\s*/\\s*(\\d{1,2})(?![\\d/])");
    private static final Pattern DAYS_AGO = Pattern.compile("(\\d+)\\s*일\\s*전");
    /** "최근 소식"(STOCK_NEWS)의 기간 표현. 날짜를 콕 집지 않는 말들 */
    private static final Pattern RECENT = Pattern.compile("요즘|요새|최근|근래|며칠|일주일|한\\s*주|이번\\s*주|지난\\s*주|이번\\s*달|지난\\s*달");
    private static final Pattern THIS_WEEK = Pattern.compile("이번\\s*주");
    private static final Pattern LAST_WEEK = Pattern.compile("지난\\s*주");
    private static final Pattern THIS_MONTH = Pattern.compile("이번\\s*달");
    private static final Pattern LAST_MONTH = Pattern.compile("지난\\s*달");

    /** 최근 소식의 기본 기간: 오늘 포함 7일 */
    static final int RECENT_DEFAULT_DAYS = 7;

    private static final Pattern WEEKDAY = Pattern.compile("(지난\\s*주|지난)?\\s*([월화수목금토일])요일");
    private static final String WEEKDAY_CHARS = "월화수목금토일";

    public record DateRange(LocalDate start, LocalDate end) {}

    /** 알아듣지 못한 표현은 최근 1년으로 넓게 잡는다 — "모르면 null"이 아니라
     * "모르면 넓게"인 이유는, 이 값은 사용자에게 보여줄 응답이 아니라 쿼리 범위라서
     * 아예 검색을 포기하는 것보다 넓게라도 찾아보는 편이 낫기 때문이다. */
    public DateRange resolve(String hint) {
        LocalDate today = LocalDate.now(KST);
        if (hint == null || hint.isBlank()) {
            return new DateRange(today.minusYears(1), today);
        }
        String h = hint.trim();

        if (h.contains("올해")) {
            return new DateRange(LocalDate.of(today.getYear(), 1, 1), today);
        }
        if (h.contains("작년")) {
            int year = today.getYear() - 1;
            return new DateRange(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31));
        }

        Matcher m;
        if ((m = MONTHS.matcher(h)).find()) {
            return new DateRange(today.minusMonths(Long.parseLong(m.group(1))), today);
        }
        if ((m = DAYS.matcher(h)).find()) {
            return new DateRange(today.minusDays(Long.parseLong(m.group(1))), today);
        }
        if ((m = YEARS.matcher(h)).find()) {
            return new DateRange(today.minusYears(Long.parseLong(m.group(1))), today);
        }

        return new DateRange(today.minusYears(1), today);
    }

    /**
     * "어제", "12월 15일" 같은 표현을 하루로 바꾼다. {@link #resolve}와 달리 모르면 넓게
     * 잡지 않고 비운다 — "그날 무슨 일"에 엉뚱한 날을 골라 답하는 것보다 날짜를 되묻는
     * 편이 낫다. 오늘 이후의 날짜도 비운다.
     *
     * <p>"어제"는 한국 날짜 기준이다. 미국 종목은 한국 아침에 끝난 장이 그 전날
     * 날짜이므로, 한국 시각 오전에 묻는 "어제"가 곧 간밤에 끝난 미국 거래일이다.
     */
    /**
     * "최근 소식"의 기간. 기간 표현이 없거나 "요즘", "최근"이면 오늘 포함 7일.
     * <ul>
     *   <li>이번 주: 이번 주 월요일 ~ 오늘 / 지난주: 지난주 월~일</li>
     *   <li>이번 달: 1일 ~ 오늘 / 지난달: 지난달 1일 ~ 말일</li>
     *   <li>최근 N일 / N개월: {@link #resolve} 와 같게</li>
     *   <li>"어제", "12월 15일"처럼 하루로 정해지면 그 하루</li>
     * </ul>
     */
    public DateRange resolveRecent(String hint) {
        return resolveRecent(hint, LocalDate.now(KST));
    }

    DateRange resolveRecent(String hint, LocalDate today) {
        DateRange fallback = new DateRange(today.minusDays(RECENT_DEFAULT_DAYS - 1), today);
        if (hint == null || hint.isBlank()) {
            return fallback;
        }
        String h = hint.trim();
        if (!WEEKDAY.matcher(h).find()) {
            if (THIS_WEEK.matcher(h).find()) {
                return new DateRange(today.with(DayOfWeek.MONDAY), today);
            }
            if (LAST_WEEK.matcher(h).find()) {
                LocalDate monday = today.minusWeeks(1).with(DayOfWeek.MONDAY);
                return new DateRange(monday, monday.plusDays(6));
            }
        }
        if (THIS_MONTH.matcher(h).find()) {
            return new DateRange(today.withDayOfMonth(1), today);
        }
        if (LAST_MONTH.matcher(h).find()) {
            LocalDate first = today.minusMonths(1).withDayOfMonth(1);
            return new DateRange(first, first.with(TemporalAdjusters.lastDayOfMonth()));
        }
        Matcher m;
        if ((m = DAYS.matcher(h)).find()) {
            return new DateRange(today.minusDays(Long.parseLong(m.group(1))), today);
        }
        if ((m = MONTHS.matcher(h)).find()) {
            return new DateRange(today.minusMonths(Long.parseLong(m.group(1))), today);
        }
        Optional<LocalDate> day = resolveDay(h, today);
        if (day.isPresent()) {
            return new DateRange(day.get(), day.get());
        }
        return fallback;
    }

    /** 하루를 콕 집지 않는 "최근" 류 표현인가. "지난주 월요일"처럼 요일이 붙으면 하루라서 아니다. */
    public boolean isRecentHint(String hint) {
        return hint != null && RECENT.matcher(hint).find() && !WEEKDAY.matcher(hint).find();
    }

    public Optional<LocalDate> resolveDay(String hint) {
        return resolveDay(hint, LocalDate.now(KST));
    }

    Optional<LocalDate> resolveDay(String hint, LocalDate today) {
        if (hint == null || hint.isBlank()) {
            return Optional.empty();
        }
        String h = hint.trim();
        LocalDate day;
        try {
            day = parseDay(h, today);
        } catch (DateTimeException e) {
            return Optional.empty();   // "2월 30일" 같은 없는 날짜
        }
        if (day == null || day.isAfter(today)) {
            return Optional.empty();
        }
        return Optional.of(day);
    }

    private LocalDate parseDay(String h, LocalDate today) {
        Matcher m;
        if ((m = FULL_DATE.matcher(h)).find()) {
            return LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
        }
        if ((m = MONTH_DAY.matcher(h)).find() || (m = SLASH_DATE.matcher(h)).find()) {
            // 연도가 없으면 올해, 올해로 잡아 미래가 되면 작년 (12월에 묻는 "1월 3일"이 아니라 1월에 묻는 "12월 30일")
            LocalDate d = LocalDate.of(today.getYear(), Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
            return d.isAfter(today) ? d.minusYears(1) : d;
        }
        // "엊그제"는 "그제"를, "그저께"는 어느 쪽도 "어제"를 포함하지 않는다 — 그래도 그제 쪽을 먼저 본다
        if (h.contains("그제") || h.contains("그저께")) {
            return today.minusDays(2);
        }
        if (h.contains("어제")) {
            return today.minusDays(1);
        }
        if (h.contains("오늘")) {
            return today;
        }
        if ((m = DAYS_AGO.matcher(h)).find()) {
            return today.minusDays(Long.parseLong(m.group(1)));
        }
        if ((m = WEEKDAY.matcher(h)).find()) {
            DayOfWeek dow = DayOfWeek.of(WEEKDAY_CHARS.indexOf(m.group(2).charAt(0)) + 1);
            String prefix = m.group(1);
            if (prefix == null) {
                return today.with(TemporalAdjusters.previousOrSame(dow));
            }
            if (prefix.contains("주")) {
                return today.minusWeeks(1).with(ChronoField.DAY_OF_WEEK, dow.getValue());
            }
            return today.with(TemporalAdjusters.previous(dow));
        }
        return null;
    }
}
