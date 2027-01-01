package com.investment.portal.application.service.calendar;

import com.investment.portal.domain.entity.calendar.MarketEvent;
import com.investment.portal.domain.entity.calendar.MarketHoliday;
import com.investment.portal.domain.repository.calendar.MarketCalendarMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 증시 개장 여부와 발표 일정. 기준 시간대는 항상 KST 다 — 서버 기본 시간대나
 * {@code LocalDate.now()} 를 쓰지 않고 {@link #clock} 을 KST 로 읽는다.
 *
 * <p>세션 날짜는 거래소 기준이다. US 세션 D 는 KST 로 D 밤에 열려 D+1 새벽에 닫힌다.
 * 주말은 {@code market_holiday} 에 없으므로 여기서 판정한다.
 */
@Service
public class MarketCalendarService {

    public static final ZoneId KST = ZoneId.of("Asia/Seoul");
    public static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    public static final String KR = "KR";
    public static final String US = "US";
    public static final List<String> MARKETS = List.of(KR, US);

    private static final LocalTime KR_OPEN = LocalTime.of(9, 0);
    private static final LocalTime KR_CLOSE = LocalTime.of(15, 30);
    private static final LocalTime US_OPEN_ET = LocalTime.of(9, 30);
    private static final LocalTime US_CLOSE_ET = LocalTime.of(16, 0);

    /** 다음 개장일을 찾을 때 넘겨 볼 최대 일수. 설·추석 연휴에 주말이 붙어도 이 안이다. */
    private static final int NEXT_OPEN_SEARCH_DAYS = 20;

    private static final Pattern KR_TICKER = Pattern.compile("^\\d{6}(\\.(KS|KQ|KX))?$");

    public enum Status { OPEN, EARLY_CLOSE, LATE_OPEN, CLOSED, WEEKEND }

    /**
     * 한 시장의 하루 세션. open/close 는 KST. 휴장(CLOSED, WEEKEND)이면 null.
     *
     * @param holiday 휴장·단축 거래일이면 그 행, 아니면 null
     */
    public record Session(String market, LocalDate date, Status status, MarketHoliday holiday,
                          LocalDateTime openKst, LocalDateTime closeKst) {
        public boolean trading() {
            return status != Status.CLOSED && status != Status.WEEKEND;
        }
    }

    private final MarketCalendarMapper mapper;
    private final Clock clock;

    @Autowired
    public MarketCalendarService(MarketCalendarMapper mapper) {
        this(mapper, Clock.system(KST));
    }

    public MarketCalendarService(MarketCalendarMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock.withZone(KST);
    }

    public LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    /** 종목 코드의 시장. 6자리 숫자(.KS/.KQ/.KX)면 KR, 나머지는 US. */
    public static String marketOf(String stockCd) {
        return stockCd != null && KR_TICKER.matcher(stockCd).matches() ? KR : US;
    }

    // ── 정규 거래 시간 ─────────────────────────────────────────────────────────

    /** 정규장 개장 시각(KST). US 는 뉴욕 09:30 을 그날의 서머타임 규칙으로 바꾼다. */
    public static LocalDateTime regularOpenKst(String market, LocalDate date) {
        return KR.equals(market) ? date.atTime(KR_OPEN) : etToKst(date, US_OPEN_ET);
    }

    /** 정규장 폐장 시각(KST). US 는 다음날 새벽이다. */
    public static LocalDateTime regularCloseKst(String market, LocalDate date) {
        return KR.equals(market) ? date.atTime(KR_CLOSE) : etToKst(date, US_CLOSE_ET);
    }

    static LocalDateTime etToKst(LocalDate date, LocalTime et) {
        return ZonedDateTime.of(date, et, NEW_YORK).withZoneSameInstant(KST).toLocalDateTime();
    }

    // ── 세션 판정 ─────────────────────────────────────────────────────────────

    public Session session(String market, LocalDate date) {
        return session(market, date, holidayMap(market, date, date));
    }

    /** 다음 거래일(date 다음 날부터). 데이터가 없는 먼 미래여도 주말만 건너뛴 날을 돌려준다. */
    public Optional<Session> nextTradingSession(String market, LocalDate date) {
        LocalDate end = date.plusDays(NEXT_OPEN_SEARCH_DAYS);
        Map<LocalDate, MarketHoliday> holidays = holidayMap(market, date.plusDays(1), end);
        for (LocalDate d = date.plusDays(1); !d.isAfter(end); d = d.plusDays(1)) {
            Session s = session(market, d, holidays);
            if (s.trading()) {
                return Optional.of(s);
            }
        }
        return Optional.empty();
    }

    /** 그 해 휴장일 데이터가 들어 있는가. 없으면 주말 외 휴장을 판정할 수 없다. */
    public boolean hasHolidayData(String market, int year) {
        return !mapper.findHolidays(List.of(market), LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31)).isEmpty();
    }

    static Session session(String market, LocalDate date, Map<LocalDate, MarketHoliday> holidays) {
        MarketHoliday h = holidays.get(date);
        if (h != null && h.closed()) {
            return new Session(market, date, Status.CLOSED, h, null, null);
        }
        DayOfWeek dow = date.getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) {
            return new Session(market, date, Status.WEEKEND, h, null, null);
        }
        LocalDateTime open = regularOpenKst(market, date);
        LocalDateTime close = regularCloseKst(market, date);
        if (h == null) {
            return new Session(market, date, Status.OPEN, null, open, close);
        }
        Status status = MarketHoliday.LATE_OPEN.equals(h.sessionType()) ? Status.LATE_OPEN : Status.EARLY_CLOSE;
        return new Session(market, date, status, h,
                h.openAtKst() != null ? h.openAtKst() : local(market, date, h.openTime(), open),
                h.closeAtKst() != null ? h.closeAtKst() : local(market, date, h.closeTime(), close));
    }

    /** 휴장일 한 행만으로 그날 세션을 만든다 (DB 조회 없이). */
    public static Session sessionOf(MarketHoliday h) {
        return session(h.market(), h.holidayDt(), Map.of(h.holidayDt(), h));
    }

    /** open_at_kst 가 비어 있을 때 현지 시각(open_time)으로 대신 계산한다. */
    private static LocalDateTime local(String market, LocalDate date, LocalTime time, LocalDateTime fallback) {
        if (time == null) {
            return fallback;
        }
        return KR.equals(market) ? date.atTime(time) : etToKst(date, time);
    }

    private Map<LocalDate, MarketHoliday> holidayMap(String market, LocalDate start, LocalDate end) {
        return mapper.findHolidays(List.of(market), start, end).stream()
                .collect(Collectors.toMap(MarketHoliday::holidayDt, Function.identity(), (a, b) -> a));
    }

    // ── 조회 ──────────────────────────────────────────────────────────────────

    public List<MarketHoliday> holidays(Collection<String> markets, LocalDate start, LocalDate end) {
        return mapper.findHolidays(markets, start, end);
    }

    public List<MarketEvent> events(Collection<String> markets, Collection<String> eventTypes,
                                    LocalDate start, LocalDate end, int minImportance, int limit) {
        return mapper.findEvents(markets, eventTypes, start, end, minImportance, limit);
    }

    /** 보유 종목의 시장. 보유 종목이 없으면 빈 목록. */
    public List<String> holdingMarkets(String userId, Long portfolioId) {
        return mapper.findHoldingMarkets(userId, portfolioId);
    }

    // ── 표시 ──────────────────────────────────────────────────────────────────

    private static final Map<String, String> US_HOLIDAY_KO = Map.ofEntries(
            Map.entry("Day after Thanksgiving", "추수감사절 다음 날"),
            Map.entry("New Year", "신정"),
            Map.entry("Martin Luther King", "마틴 루서 킹 데이"),
            Map.entry("Washington", "대통령의 날"),
            Map.entry("Good Friday", "성금요일"),
            Map.entry("Memorial", "메모리얼 데이"),
            Map.entry("Juneteenth", "준틴스"),
            Map.entry("Independence", "독립기념일"),
            Map.entry("Labor Day", "노동절"),
            Map.entry("Thanksgiving", "추수감사절"),
            Map.entry("Christmas", "크리스마스"));

    /** 휴장 이유. 미국 휴일 이름은 영어로 들어 있어 한국어로 바꾼다. 대체 휴일이면 "대체 휴일"을 붙인다. */
    public static String holidayLabel(MarketHoliday h) {
        String name = h.holidayName();
        if (name == null || !US.equals(h.market())) {
            return name;
        }
        // "Day after Thanksgiving" 이 "Thanksgiving" 보다 먼저 맞아야 한다
        String ko = US_HOLIDAY_KO.entrySet().stream()
                .filter(e -> name.contains(e.getKey()))
                .max((a, b) -> Integer.compare(a.getKey().length(), b.getKey().length()))
                .map(Map.Entry::getValue).orElse(name);
        return name.contains("(observed)") ? ko + " 대체 휴일" : ko;
    }
}
