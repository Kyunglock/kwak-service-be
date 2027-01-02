package com.investment.portal.application.service.qa;

import com.investment.portal.application.dto.qa.MarketQuestionResponse;
import com.investment.portal.application.service.calendar.MarketCalendarService;
import com.investment.portal.application.service.calendar.MarketCalendarService.Session;
import com.investment.portal.application.service.calendar.MarketCalendarService.Status;
import com.investment.portal.domain.entity.calendar.MarketEvent;
import com.investment.portal.domain.entity.calendar.MarketHoliday;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 증시 일정 질문(MARKET_CALENDAR)에 답한다. "오늘 한국장 열려?", "다음 FOMC 언제야?",
 * "이번 주 주요 일정", "추석에 국장 쉬어?" 같은 질문이다.
 *
 * <p>답은 LLM 서술 없이 DB 값으로 직접 만든다 — 날짜·시각은 틀리면 안 되는 사실이고,
 * 서술 모델이 옮기다 바꿀 여지를 두지 않는다. 날짜·시각은 전부 KST 다.
 */
@Component
@RequiredArgsConstructor
public class MarketCalendarAnswerer {

    static final String TYPE = QuestionType.MARKET_CALENDAR.name();

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final String WEEKDAYS = "월화수목금토일";
    private static final int LIST_LIMIT = 20;

    private final MarketCalendarService calendar;

    // ── 질문 판별 (공백을 지운 문장에 건다) ──────────────────────────────────────

    private static final Pattern KR_MARKET = Pattern.compile(
            "한국장|(?<!미)국장|한국증시|국내증시|국내장|한국시장|한국주식시장|코스피|코스닥|(?i:krx)|한국거래소|유가증권시장");
    private static final Pattern US_MARKET = Pattern.compile(
            "미국장|미장|미국증시|미국시장|미국주식시장|뉴욕증시|뉴욕장|나스닥|(?i:nyse)|뉴욕거래소|월가");
    private static final Pattern KR_SCOPE = Pattern.compile(KR_MARKET.pattern() + "|한국|국내|한은");
    private static final Pattern US_SCOPE = Pattern.compile(US_MARKET.pattern() + "|미국|연준");
    /** 시장 이름 없이 "오늘 장 열려?"처럼 쓰는 경우 */
    private static final Pattern BARE_MARKET = Pattern.compile("(?:^|오늘|내일|모레|글피|어제|일|요일|에|날|주식)장(?:은|이|도|은요)?");

    private static final Pattern STRONG_OPEN = Pattern.compile(
            "휴장|개장|폐장|거래일|거래시간|장시간|장운영|몇시에열|몇시까지|언제열|언제닫|마감시간");
    private static final Pattern OPEN_VERB = Pattern.compile(
            "열려|열리|열어|열렸|열림|열까|열지|열나|쉬어|쉬나|쉬냐|쉬는|쉬었|쉼|쉬지|쉬죠|안해|안하|해\\?|해요|했어|하나|하냐|하는지|하는날|해$");
    /** 소식·등락을 묻는 질문은 일정 질문이 아니다("오늘 미장 어땠어?"는 시황 브리핑) */
    private static final Pattern NEWSY = Pattern.compile(
            "뉴스|소식|무슨일|왜|어땠|어때|어떻|요약|브리핑|시황|분위기|흐름|수익률|올랐|내렸|떨어|하락|상승|폭락|급등|급락");
    private static final Pattern SCHEDULE = Pattern.compile(
            "일정|캘린더|이벤트|발표(?:일|날|예정)|지표발표|경제지표");
    private static final Pattern NOT_MARKET_SCHEDULE = Pattern.compile("실적|배당|공모|상장|청약|주총|주주총회");
    /** 지난 발표의 결과를 묻는 말 — 일정이 아니다 */
    private static final Pattern PAST_RESULT = Pattern.compile("어땠|결과|얼마|예상치|전망|컨센서스|수치|나왔");
    private static final Pattern HOLIDAY_LIST = Pattern.compile("휴장일|쉬는날|휴일");
    private static final Pattern ALL = Pattern.compile("전체|모든|전부|다보여|다알려");

    /** 한국어 휴일 표현 → DB holiday_name 에 들어 있는 말. 미국 휴일은 영어로 들어 있다. */
    private static final Map<Pattern, List<String>> HOLIDAY_KEYS = new LinkedHashMap<>();
    static {
        HOLIDAY_KEYS.put(Pattern.compile("추석|한가위"), List.of("추석"));
        HOLIDAY_KEYS.put(Pattern.compile("설날|구정|설(?=연휴|에|때|당일|전날|다음날|쇠)"), List.of("설날"));
        HOLIDAY_KEYS.put(Pattern.compile("크리스마스|성탄"), List.of("성탄절", "Christmas"));
        HOLIDAY_KEYS.put(Pattern.compile("추수감사절|땡스기빙|(?i:thanksgiving)"), List.of("Thanksgiving"));
        HOLIDAY_KEYS.put(Pattern.compile("독립기념일"), List.of("Independence"));
        HOLIDAY_KEYS.put(Pattern.compile("노동절|근로자의날"), List.of("노동절", "Labor Day"));
        HOLIDAY_KEYS.put(Pattern.compile("신정|새해첫날"), List.of("신정", "New Year"));
        HOLIDAY_KEYS.put(Pattern.compile("연말|폐장일"), List.of("연말"));
        HOLIDAY_KEYS.put(Pattern.compile("어린이날"), List.of("어린이날"));
        HOLIDAY_KEYS.put(Pattern.compile("부처님오신날|석가탄신일|초파일"), List.of("부처님"));
        HOLIDAY_KEYS.put(Pattern.compile("삼일절|3[.·]1절"), List.of("삼일절"));
        HOLIDAY_KEYS.put(Pattern.compile("광복절"), List.of("광복절"));
        HOLIDAY_KEYS.put(Pattern.compile("개천절"), List.of("개천절"));
        HOLIDAY_KEYS.put(Pattern.compile("한글날"), List.of("한글날"));
        HOLIDAY_KEYS.put(Pattern.compile("제헌절"), List.of("제헌절"));
        HOLIDAY_KEYS.put(Pattern.compile("현충일"), List.of("현충일"));
        HOLIDAY_KEYS.put(Pattern.compile("굿프라이데이|성금요일"), List.of("Good Friday"));
        HOLIDAY_KEYS.put(Pattern.compile("메모리얼데이|현충일\\(미국\\)"), List.of("Memorial"));
        HOLIDAY_KEYS.put(Pattern.compile("마틴루터킹|(?i:mlk)"), List.of("Martin Luther"));
        HOLIDAY_KEYS.put(Pattern.compile("대통령의날"), List.of("Washington"));
        HOLIDAY_KEYS.put(Pattern.compile("준틴스|(?i:juneteenth)"), List.of("Juneteenth"));
    }

    static final Map<String, String> EVENT_LABEL = Map.ofEntries(
            Map.entry("FOMC", "FOMC 금리 결정"),
            Map.entry("BOK_RATE", "한국은행 금통위 기준금리 결정"),
            Map.entry("CPI", "미국 소비자물가지수(CPI)"),
            Map.entry("KR_CPI", "한국 소비자물가동향"),
            Map.entry("NFP", "미국 고용보고서"),
            Map.entry("KR_EMP", "한국 고용동향"),
            Map.entry("PPI", "미국 생산자물가지수(PPI)"),
            Map.entry("JOLTS", "미국 구인·이직보고서(JOLTS)"),
            Map.entry("GDP", "미국 GDP"),
            Map.entry("PCE", "미국 PCE 물가"),
            Map.entry("KR_IND", "한국 산업활동동향"),
            Map.entry("KR_EXPIRY", "한국 선물·옵션 동시만기"),
            Map.entry("US_EXPIRY", "미국 선물·옵션 동시만기"));

    /** 분류 AI 없이 일정 질문으로 바로 처리해도 되는가. 애매하면 false — AI 분류에 맡긴다. */
    public static boolean matches(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String c = compact(text);
        if (NEWSY.matcher(c).find()) {
            return false;
        }
        if (isOpenQuestion(c)) {
            return true;
        }
        if (!eventTypes(c).isEmpty() && !PAST_RESULT.matcher(c).find()) {
            return true;
        }
        return SCHEDULE.matcher(c).find() && !NOT_MARKET_SCHEDULE.matcher(c).find();
    }

    private static boolean isOpenQuestion(String c) {
        if (STRONG_OPEN.matcher(c).find()) {
            return true;
        }
        boolean market = KR_MARKET.matcher(c).find() || US_MARKET.matcher(c).find() || BARE_MARKET.matcher(c).find();
        return market && OPEN_VERB.matcher(c).find();
    }

    private static String compact(String text) {
        return text.replaceAll("\\s+", "");
    }

    // ── 답변 ─────────────────────────────────────────────────────────────────

    /**
     * @param question   질문 원문
     * @param periodHint 분류 AI 가 옮긴 날짜·기간 표현. 없으면 질문 원문에서 찾는다
     */
    public MarketQuestionResponse answer(String question, String periodHint) {
        String c = compact((periodHint == null ? "" : periodHint + " ") + (question == null ? "" : question));
        LocalDate today = calendar.today();
        List<String> markets = markets(c);

        Set<String> types = eventTypes(c);
        if (!types.isEmpty()) {
            return respond(eventAnswer(c, types, today));
        }
        if (koreanGdp(c)) {
            return respond("한국 GDP 발표 일정은 아직 등록되지 않았어요. 미국 GDP 일정은 \"미국 GDP 언제 발표해?\"로 물어봐 주세요.");
        }
        List<String> holidayKeys = holidayKeys(c);
        if (!holidayKeys.isEmpty()) {
            return respond(holidayNameAnswer(c, holidayKeys, markets, today));
        }
        Optional<LocalDate> day = parseDay(c, today);
        if (HOLIDAY_LIST.matcher(c).find() && day.isEmpty()) {
            return respond(holidayListAnswer(c, markets, today));
        }
        if (isOpenQuestion(c) || day.isPresent() && !SCHEDULE.matcher(c).find()) {
            LocalDate date = day.orElse(today);
            return respond(markets.stream().map(m -> sessionAnswer(m, date, today))
                    .collect(Collectors.joining("\n")));
        }
        return respond(scheduleAnswer(c, markets, today));
    }

    private static MarketQuestionResponse respond(String answer) {
        return new MarketQuestionResponse(TYPE, null, answer, List.of());
    }

    /** 질문에 나온 시장. 한쪽만 나오면 그 시장, 아니면 둘 다. */
    private static List<String> markets(String c) {
        boolean kr = KR_SCOPE.matcher(c).find();
        boolean us = US_SCOPE.matcher(c).find();
        if (kr && !us) return List.of(MarketCalendarService.KR);
        if (us && !kr) return List.of(MarketCalendarService.US);
        return MarketCalendarService.MARKETS;
    }

    // ── 개장 여부 ─────────────────────────────────────────────────────────────

    /** "오늘은 신정으로 한국장이 휴장이에요. 1월 4일(월) 10:00에 개장해요(새해 첫 거래일 지연 개장)." */
    String sessionAnswer(String market, LocalDate date, LocalDate today) {
        Session s = calendar.session(market, date);
        String name = marketName(market);
        String day = dayLabel(date, today);
        boolean past = date.isBefore(today);
        StringBuilder sb = new StringBuilder();

        if (MarketCalendarService.US.equals(market) && date.equals(today)) {
            sb.append(runningUsSession(today));
        }

        switch (s.status()) {
            case CLOSED -> {
                String reason = MarketCalendarService.holidayLabel(s.holiday());
                sb.append("%s은 %s%s %s이 휴장%s.".formatted(day, reason, roJosa(reason), name, past ? "이었어요" : "이에요"));
            }
            case WEEKEND -> sb.append("%s은 %s이라 %s이 %s.".formatted(day,
                    date.getDayOfWeek() == DayOfWeek.SATURDAY ? "토요일" : "일요일", name, past ? "열리지 않았어요" : "열리지 않아요"));
            case OPEN -> sb.append("%s %s은 %s에 %s.".formatted(day, name, hours(s), past ? "열렸어요" : "열려요"));
            case EARLY_CLOSE -> sb.append("%s %s은 %s 조기 폐장일이에요. %s에 %s.".formatted(day, name,
                    MarketCalendarService.holidayLabel(s.holiday()), hours(s), past ? "열렸어요" : "열려요"));
            case LATE_OPEN -> sb.append("%s %s은 %s 지연 개장일이에요. %s에 %s.".formatted(day, name,
                    MarketCalendarService.holidayLabel(s.holiday()), hours(s), past ? "열렸어요" : "열려요"));
        }
        if (!s.trading() && !past) {
            calendar.nextTradingSession(market, date).ifPresent(next -> sb.append(' ').append(nextOpen(next)));
        }
        if ((s.status() == Status.OPEN || s.status() == Status.WEEKEND) && !calendar.hasHolidayData(market, date.getYear())) {
            sb.append(" 다만 %d년 %s 휴장일 정보가 아직 없어 주말만 반영했어요.".formatted(date.getYear(), name));
        }
        return sb.toString();
    }

    /** KST 새벽(00:00~06:00)에는 어젯밤 시작한 미국 세션이 아직 진행 중일 수 있다. */
    private String runningUsSession(LocalDate today) {
        LocalDateTime now = calendar.now();
        if (now.getHour() >= 6 && now.toLocalDate().equals(today)) {
            return "";
        }
        Session prev = calendar.session(MarketCalendarService.US, today.minusDays(1));
        if (prev.trading() && now.isBefore(prev.closeKst()) && !now.isBefore(prev.openKst())) {
            return "지금은 어젯밤 시작한 미국장(%s 세션)이 진행 중이고 %s에 마감해요. "
                    .formatted(shortDate(prev.date()), prev.closeKst().format(TIME));
        }
        return "지금 진행 중인 미국장은 없어요. ";
    }

    private String nextOpen(Session next) {
        String when = "%s %s에 개장해요".formatted(shortDate(next.date()), next.openKst().format(TIME));
        if (next.status() == Status.LATE_OPEN) {
            return when + "(" + MarketCalendarService.holidayLabel(next.holiday()) + " 지연 개장).";
        }
        return when + ".";
    }

    /** "09:00~15:30" / "23:30~다음날 06:00(한국 시간)" */
    private static String hours(Session s) {
        String close = s.closeKst().toLocalDate().isAfter(s.openKst().toLocalDate())
                ? "다음날 " + s.closeKst().format(TIME) : s.closeKst().format(TIME);
        return s.openKst().format(TIME) + "~" + close + "(한국 시간)";
    }

    // ── 휴일 이름 ─────────────────────────────────────────────────────────────

    private static List<String> holidayKeys(String c) {
        List<String> keys = new ArrayList<>();
        HOLIDAY_KEYS.forEach((p, k) -> {
            if (p.matcher(c).find()) keys.addAll(k);
        });
        return keys;
    }

    /** "추석에 국장 쉬어?" — 그 휴일의 휴장·단축 거래일을 모두 보여 준다. 다가오는 것을 먼저 보고, 없으면 올해 지난 것. */
    private String holidayNameAnswer(String c, List<String> keys, List<String> markets, LocalDate today) {
        List<MarketHoliday> all = calendar.holidays(MarketCalendarService.MARKETS,
                today.withDayOfYear(1), today.plusYears(1));
        List<MarketHoliday> hits = all.stream()
                .filter(h -> keys.stream().anyMatch(k -> h.holidayName() != null && h.holidayName().contains(k)))
                .toList();
        List<MarketHoliday> upcoming = hits.stream().filter(h -> !h.holidayDt().isBefore(today)).toList();
        List<MarketHoliday> chosen = upcoming.isEmpty() ? hits : upcoming;
        // 같은 휴일이 해마다 있으면 가장 가까운 해 것만
        if (!chosen.isEmpty()) {
            int year = chosen.get(0).holidayDt().getYear();
            chosen = chosen.stream().filter(h -> h.holidayDt().getYear() == year).toList();
        }

        String asked = questionHolidayName(c);
        List<String> lines = new ArrayList<>();
        for (String market : markets) {
            List<MarketHoliday> mine = chosen.stream().filter(h -> market.equals(h.market())).toList();
            String name = marketName(market);
            if (mine.isEmpty()) {
                lines.add(chosen.isEmpty()
                        ? "%s에 %s이 따로 쉬는 날은 등록돼 있지 않아요. 주말과 겹치면 따로 휴장하지 않아요.".formatted(asked, name)
                        : "%s에도 %s은 휴장하지 않아요.".formatted(asked, name));
                continue;
            }
            for (MarketHoliday h : mine) {
                lines.add(holidayLine(h));
            }
            MarketHoliday last = mine.get(mine.size() - 1);
            if (!last.holidayDt().isBefore(today)) {
                Session s = calendar.session(market, last.holidayDt());
                if (!s.trading()) {
                    calendar.nextTradingSession(market, last.holidayDt())
                            .ifPresent(next -> lines.add("%s 다음 개장: %s".formatted(name, nextOpen(next).replace("에 개장해요", ""))));
                }
            }
        }
        return String.join("\n", lines);
    }

    /** 질문에서 휴일 표현만 뽑아 되돌려 쓴다("추석에도 미국장은…") */
    private static String questionHolidayName(String c) {
        for (Pattern p : HOLIDAY_KEYS.keySet()) {
            Matcher m = p.matcher(c);
            if (m.find()) return m.group();
        }
        return "그날";
    }

    /** "9월 14일(화) 한국장 휴장 — 추석 연휴" */
    private static String holidayLine(MarketHoliday h) {
        String name = marketName(h.market());
        String label = MarketCalendarService.holidayLabel(h);
        String date = shortDate(h.holidayDt());
        if (h.closed()) {
            return "%s %s 휴장 — %s".formatted(date, name, label);
        }
        Session s = MarketCalendarService.sessionOf(h);
        String kind = MarketHoliday.LATE_OPEN.equals(h.sessionType()) ? "지연 개장" : "조기 폐장";
        return "%s %s %s — %s, %s".formatted(date, name, kind, label, hours(s));
    }

    /** "올해 휴장일", "다음 주 휴장일" — 기간의 휴장·단축 거래일 목록. 기간이 없으면 다가오는 것 몇 개. */
    private String holidayListAnswer(String c, List<String> markets, LocalDate today) {
        Optional<Range> range = parseRange(c, today);
        Range r = range.orElse(new Range(today, today.plusYears(1)));
        List<MarketHoliday> rows = calendar.holidays(markets, r.start(), r.end());
        if (range.isEmpty()) {
            rows = rows.stream().limit(6).toList();
        }
        String scope = markets.size() == 1 ? marketName(markets.get(0)) + " " : "";
        if (rows.isEmpty()) {
            return "%s기간에 등록된 %s휴장일이 없어요.".formatted(rangeLabel(r) + " ", scope);
        }
        String head = range.isPresent()
                ? "%s %s휴장·단축 거래일이에요.".formatted(rangeLabel(r), scope)
                : "다가오는 %s휴장·단축 거래일이에요.".formatted(scope);
        return head + "\n" + rows.stream().limit(LIST_LIMIT).map(h -> holidayLine(h))
                .collect(Collectors.joining("\n"));
    }

    // ── 발표 일정 ─────────────────────────────────────────────────────────────

    /** 질문이 가리키는 발표 종류(event_type). 나라가 정해지지 않으면 둘 다. */
    static Set<String> eventTypes(String c) {
        Set<String> t = new LinkedHashSet<>();
        String u = c.toUpperCase();
        boolean kr = KR_SCOPE.matcher(c).find();
        boolean us = US_SCOPE.matcher(c).find();
        boolean onlyKr = kr && !us;
        boolean onlyUs = us && !kr;

        if (u.contains("FOMC") || c.contains("연준") || c.contains("파월")) t.add("FOMC");
        if (c.contains("금통위") || c.contains("한은") || c.contains("한국은행")) t.add("BOK_RATE");
        if (t.isEmpty() && (c.contains("기준금리") || c.contains("금리결정") || c.contains("금리발표") || c.contains("금리회의"))) {
            if (!onlyUs) t.add("BOK_RATE");
            if (!onlyKr) t.add("FOMC");
        }
        if (u.contains("CPI") || c.contains("소비자물가") || c.contains("물가지수") || c.contains("물가발표") || c.contains("물가지표")) {
            if (onlyKr) t.add("KR_CPI");
            else if (onlyUs || u.contains("CPI")) t.add("CPI");
            else { t.add("CPI"); t.add("KR_CPI"); }
        }
        if (u.contains("PPI") || c.contains("생산자물가")) t.add("PPI");
        if (u.contains("NFP") || c.contains("고용보고서") || c.contains("비농업")) {
            t.add("NFP");
        } else if (c.contains("고용동향")) {
            t.add("KR_EMP");
        } else if (c.contains("고용지표") || c.contains("실업률") || c.contains("고용발표") || c.contains("고용통계")) {
            if (!onlyUs) t.add("KR_EMP");
            if (!onlyKr) t.add("NFP");
        }
        if (u.contains("JOLTS") || c.contains("구인이직") || c.contains("구인·이직") || c.contains("구인건수")) t.add("JOLTS");
        if ((u.contains("GDP") || c.contains("성장률")) && !onlyKr) t.add("GDP");
        if (u.contains("PCE") || c.contains("개인소비지출")) t.add("PCE");
        if (c.contains("산업활동") || c.contains("산업생산")) t.add("KR_IND");
        if (c.contains("만기") || c.contains("네마녀") || c.contains("쿼드러플") || c.contains("위칭")) {
            if (c.contains("네마녀") || c.contains("쿼드러플") || c.contains("위칭")) t.add("US_EXPIRY");
            else {
                if (!onlyUs) t.add("KR_EXPIRY");
                if (!onlyKr) t.add("US_EXPIRY");
            }
        }
        return t;
    }

    private static boolean koreanGdp(String c) {
        boolean kr = KR_SCOPE.matcher(c).find();
        boolean us = US_SCOPE.matcher(c).find();
        return (c.toUpperCase().contains("GDP") || c.contains("성장률")) && kr && !us;
    }

    /**
     * 기간이 있으면("이번 달 CPI") 그 기간의 일정을, 없으면 종류마다 다음 일정 하나를 답한다.
     * 오늘 이미 발표 시각이 지난 일정은 "다음"에서 뺀다.
     */
    private String eventAnswer(String c, Set<String> types, LocalDate today) {
        Optional<Range> range = parseRange(c, today).or(() -> parseDay(c, today).map(d -> new Range(d, d)));
        if (range.isPresent()) {
            Range r = range.get();
            List<MarketEvent> rows = calendar.events(null, types, r.start(), r.end(), 1, LIST_LIMIT + 1);
            String what = types.stream().map(EVENT_LABEL::get).collect(Collectors.joining(", "));
            if (rows.isEmpty()) {
                return "%s에 등록된 %s 일정이 없어요.".formatted(rangeLabel(r), what);
            }
            return "%s %s 일정이에요(한국 시간).\n".formatted(rangeLabel(r), what) + eventLines(rows);
        }

        LocalDateTime now = calendar.now();
        List<String> lines = new ArrayList<>();
        for (String type : types) {
            Optional<MarketEvent> next = calendar.events(null, List.of(type), today, today.plusYears(1), 1, 3).stream()
                    .filter(e -> !(e.eventDt().equals(today) && e.eventTime() != null && e.eventTime().isBefore(now.toLocalTime())))
                    .findFirst();
            lines.add(next.map(e -> "다음 %s: %s".formatted(e.title(), eventWhen(e)))
                    .orElse("%s: 등록된 다음 일정이 없어요. 일정은 매년 연말에 다음 해분을 추가해요.".formatted(EVENT_LABEL.get(type))));
        }
        return String.join("\n", lines) + (lines.size() > 0 ? "\n(한국 시간 기준)" : "");
    }

    /** "1월 13일(수) 22:30 (2026년 12월분)" */
    private static String eventWhen(MarketEvent e) {
        String when = shortDate(e.eventDt()) + " " + (e.eventTime() == null ? "시각 미정" : e.eventTime().format(TIME));
        String period = refPeriod(e.refPeriod());
        return period == null ? when : when + " (" + period + ")";
    }

    /** "1월 13일(수) 22:30 미국 소비자물가지수(CPI) (2026년 12월분)" */
    private static String eventLine(MarketEvent e) {
        String line = shortDate(e.eventDt()) + " " + (e.eventTime() == null ? "시각 미정" : e.eventTime().format(TIME))
                + " " + e.title();
        String period = refPeriod(e.refPeriod());
        return period == null ? line : line + " (" + period + ")";
    }

    private static String eventLines(List<MarketEvent> rows) {
        String body = rows.stream().limit(LIST_LIMIT)
                .map(MarketCalendarAnswerer::eventLine)
                .collect(Collectors.joining("\n"));
        return rows.size() > LIST_LIMIT ? body + "\n…더 있어요." : body;
    }

    private static final Pattern MONTH_PERIOD = Pattern.compile("^(\\d{4})-(\\d{2})$");
    private static final Pattern QUARTER_PERIOD = Pattern.compile("^(\\d{4})Q([1-4])$");

    /** "2026-12" → "2026년 12월분", "2027Q1" → "2027년 1분기분" */
    static String refPeriod(String raw) {
        if (raw == null || raw.isBlank()) return null;
        Matcher m;
        if ((m = MONTH_PERIOD.matcher(raw.trim())).matches()) {
            return m.group(1) + "년 " + Integer.parseInt(m.group(2)) + "월분";
        }
        if ((m = QUARTER_PERIOD.matcher(raw.trim())).matches()) {
            return m.group(1) + "년 " + m.group(2) + "분기분";
        }
        return raw;
    }

    // ── 기간 일정 ─────────────────────────────────────────────────────────────

    /** "이번 주 주요 일정" — 기간(기본 오늘부터 7일)의 휴장일과 발표 일정(기본 중요도 2 이상). */
    private String scheduleAnswer(String c, List<String> markets, LocalDate today) {
        Range r = parseRange(c, today).or(() -> parseDay(c, today).map(d -> new Range(d, d)))
                .orElse(new Range(today, today.plusDays(6)));
        int minImportance = ALL.matcher(c).find() ? 1 : 2;
        List<MarketEvent> events = calendar.events(markets, null, r.start(), r.end(), minImportance, LIST_LIMIT + 1);
        List<MarketHoliday> holidays = calendar.holidays(markets, r.start(), r.end());

        record Line(LocalDate date, String sortKey, String text) {}
        List<Line> lines = new ArrayList<>();
        for (MarketHoliday h : holidays) {
            lines.add(new Line(h.holidayDt(), "", holidayLine(h)));
        }
        for (MarketEvent e : events) {
            lines.add(new Line(e.eventDt(), e.eventTime() == null ? "99" : e.eventTime().toString(),
                    eventLine(e)));
        }
        String scope = markets.size() == 1 ? marketName(markets.get(0)) + " " : "";
        if (lines.isEmpty()) {
            return "%s에 등록된 %s주요 일정과 휴장일이 없어요.".formatted(rangeLabel(r), scope);
        }
        lines.sort(Comparator.comparing(Line::date).thenComparing(Line::sortKey));
        String body = lines.stream().limit(LIST_LIMIT).map(Line::text).collect(Collectors.joining("\n"));
        if (lines.size() > LIST_LIMIT || events.size() > LIST_LIMIT) body += "\n…더 있어요.";
        return "%s %s주요 일정이에요(한국 시간).\n%s".formatted(rangeLabel(r), scope, body);
    }

    // ── 날짜·기간 해석 (미래 쪽으로 읽는다) ────────────────────────────────────

    record Range(LocalDate start, LocalDate end) {}

    private static final Pattern FULL_DATE = Pattern.compile("(\\d{4})[-./년](\\d{1,2})[-./월](\\d{1,2})");
    private static final Pattern MONTH_DAY = Pattern.compile("(\\d{1,2})월(\\d{1,2})일");
    private static final Pattern SLASH_DATE = Pattern.compile("(?<![\\d/])(\\d{1,2})/(\\d{1,2})(?![\\d/])");
    private static final Pattern WEEKDAY = Pattern.compile("(이번주|다음주|담주)?([월화수목금토일])요일");
    private static final Pattern MONTH_ONLY = Pattern.compile("(?<!\\d)(\\d{1,2})월(?!\\d)");

    /** 하루를 가리키는 표현. 연도가 없는 날짜가 한 달 넘게 지났으면 내년으로 본다. */
    static Optional<LocalDate> parseDay(String c, LocalDate today) {
        try {
            Matcher m;
            if ((m = FULL_DATE.matcher(c)).find()) {
                return Optional.of(LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))));
            }
            if ((m = MONTH_DAY.matcher(c)).find() || (m = SLASH_DATE.matcher(c)).find()) {
                LocalDate d = LocalDate.of(today.getYear(), Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
                return Optional.of(d.isBefore(today.minusMonths(1)) ? d.plusYears(1) : d);
            }
        } catch (DateTimeException e) {
            return Optional.empty();
        }
        if (c.contains("글피")) return Optional.of(today.plusDays(3));
        if (c.contains("모레")) return Optional.of(today.plusDays(2));
        if (c.contains("내일")) return Optional.of(today.plusDays(1));
        if (c.contains("그제") || c.contains("그저께")) return Optional.of(today.minusDays(2));
        if (c.contains("어제")) return Optional.of(today.minusDays(1));
        if (c.contains("오늘")) return Optional.of(today);
        Matcher m = WEEKDAY.matcher(c);
        if (m.find()) {
            DayOfWeek dow = DayOfWeek.of(WEEKDAYS.indexOf(m.group(2).charAt(0)) + 1);
            if (m.group(1) == null) return Optional.of(today.with(TemporalAdjusters.nextOrSame(dow)));
            LocalDate monday = today.with(DayOfWeek.MONDAY);
            return Optional.of((m.group(1).equals("이번주") ? monday : monday.plusWeeks(1)).plusDays(dow.getValue() - 1));
        }
        return Optional.empty();
    }

    /** 여러 날을 가리키는 표현. 없으면 빈 값. */
    static Optional<Range> parseRange(String c, LocalDate today) {
        if (WEEKDAY.matcher(c).find()) {
            return Optional.empty();   // "다음 주 월요일"은 하루
        }
        LocalDate monday = today.with(DayOfWeek.MONDAY);
        if (c.contains("이번주") || c.contains("금주")) return Optional.of(new Range(today, monday.plusDays(6)));
        if (c.contains("다음주") || c.contains("담주")) return Optional.of(new Range(monday.plusWeeks(1), monday.plusWeeks(1).plusDays(6)));
        if (c.contains("이번달")) return Optional.of(new Range(today, today.with(TemporalAdjusters.lastDayOfMonth())));
        if (c.contains("다음달")) {
            LocalDate first = today.plusMonths(1).withDayOfMonth(1);
            return Optional.of(new Range(first, first.with(TemporalAdjusters.lastDayOfMonth())));
        }
        if (c.contains("올해") || c.contains("남은")) return Optional.of(new Range(today, today.withDayOfYear(today.lengthOfYear())));
        if (c.contains("내년")) {
            LocalDate first = LocalDate.of(today.getYear() + 1, 1, 1);
            return Optional.of(new Range(first, first.withDayOfYear(first.lengthOfYear())));
        }
        if (!MONTH_DAY.matcher(c).find() && !FULL_DATE.matcher(c).find()) {
            Matcher m = MONTH_ONLY.matcher(c);
            if (m.find()) {
                int month = Integer.parseInt(m.group(1));
                if (month >= 1 && month <= 12) {
                    LocalDate first = LocalDate.of(today.getYear(), month, 1);
                    if (first.with(TemporalAdjusters.lastDayOfMonth()).isBefore(today)) first = first.plusYears(1);
                    return Optional.of(new Range(first, first.with(TemporalAdjusters.lastDayOfMonth())));
                }
            }
        }
        return Optional.empty();
    }

    // ── 표기 ─────────────────────────────────────────────────────────────────

    static String marketName(String market) {
        return MarketCalendarService.KR.equals(market) ? "한국장" : "미국장";
    }

    /** "1월 4일(월)" */
    static String shortDate(LocalDate d) {
        return "%d월 %d일(%c)".formatted(d.getMonthValue(), d.getDayOfMonth(), WEEKDAYS.charAt(d.getDayOfWeek().getValue() - 1));
    }

    /** "오늘(1월 1일 금)" / "1월 4일(월)" */
    static String dayLabel(LocalDate d, LocalDate today) {
        String rel = d.equals(today) ? "오늘" : d.equals(today.plusDays(1)) ? "내일"
                : d.equals(today.minusDays(1)) ? "어제" : d.equals(today.plusDays(2)) ? "모레" : null;
        if (rel == null) return shortDate(d);
        return "%s(%d월 %d일 %c)".formatted(rel, d.getMonthValue(), d.getDayOfMonth(),
                WEEKDAYS.charAt(d.getDayOfWeek().getValue() - 1));
    }

    private static String rangeLabel(Range r) {
        if (r.start().equals(r.end())) return shortDate(r.start());
        return shortDate(r.start()) + "~" + shortDate(r.end());
    }

    /** 받침이 있으면(ㄹ 제외) "으로", 없으면 "로". 한글이 아니면 "(으)로". */
    static String roJosa(String word) {
        if (word == null || word.isEmpty()) return "로";
        char last = word.charAt(word.length() - 1);
        if (last < 0xAC00 || last > 0xD7A3) return "(으)로";
        int jong = (last - 0xAC00) % 28;
        return jong == 0 || jong == 8 ? "로" : "으로";
    }
}
