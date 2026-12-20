package com.investment.portal.weather;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

import static com.investment.portal.weather.WeatherService.Entry;

record WeatherBoard(List<Forecast> forecasts, List<Score> scores, Score best, Score worst) {
    record Forecast(long id, long player, String name, boolean proxy, boolean mine, boolean canStop,
                    String ticker, String benchmark, String direction, String evidence,
                    LocalDate startDay, LocalDate targetDay, LocalDate baseDay, LocalDate quoteDay,
                    BigDecimal basePrice, BigDecimal baseIndex, BigDecimal price, BigDecimal indexValue,
                    Double stockReturn, Double indexReturn, Double excess, Boolean hit,
                    LocalDateTime finishedAt, String reason) {}
    record Score(long player, String name, boolean proxy, int total, int hits, int reverseHits,
                 int streak, int longestWin, int longestLoss, double average) {
        double rate() { return (double) hits / total; }
    }

    private static double change(BigDecimal price, BigDecimal base) {
        return price.subtract(base).scaleByPowerOfTen(2).divide(base, MathContext.DECIMAL64).doubleValue();
    }

    static Forecast forecast(Entry e, long player, String user, boolean admin) {
        boolean proxy = e.guest() != null;
        String name = proxy ? e.guest() : e.nickname() == null ? "회원 " + player : e.nickname();
        boolean owner = proxy ? admin : e.playerKey().equals("m:" + user);
        Double stock = null, index = null, excess = null;
        Boolean hit = null;
        if (e.price() != null) {
            stock = change(e.price(), e.basePrice());
            index = change(e.indexValue(), e.baseIndex());
            // Compare unrounded ratios, including exact ties.
            var delta = e.price().multiply(e.baseIndex()).subtract(e.indexValue().multiply(e.basePrice()));
            excess = delta.scaleByPowerOfTen(2).divide(e.basePrice().multiply(e.baseIndex()), MathContext.DECIMAL64).doubleValue();
            if (e.finishedAt() != null) hit = e.direction().equals("UP") ? delta.signum() >= 0 : delta.signum() <= 0;
        }
        return new Forecast(e.id(),player,name,proxy,owner && !proxy,owner && e.finishedAt() == null,e.ticker(),
                WeatherQuotes.Market.of(e.ticker()).symbol,e.direction(),e.evidence(),e.startDay(),e.targetDay(),
                e.baseDay(),e.quoteDay(),e.basePrice(),e.baseIndex(),e.price(),e.indexValue(),
                stock,index,excess,hit,e.finishedAt(),e.reason());
    }

    static WeatherBoard build(List<Entry> entries, String user, boolean admin, LocalDate day, boolean week) {
        var ids = entries.stream().collect(Collectors.toMap(Entry::playerKey, Entry::id, Long::min));
        var rows = entries.stream().map(e -> forecast(e, ids.get(e.playerKey()), user, admin)).toList();
        LocalDate from = week ? day.with(DayOfWeek.MONDAY) : day;
        List<Score> scores = new ArrayList<>(), month = new ArrayList<>();
        for (var group : rows.stream().filter(f -> f.hit != null)
                .sorted(Comparator.comparing(Forecast::finishedAt).thenComparingLong(Forecast::id))
                .collect(Collectors.groupingBy(Forecast::player)).values()) {
            var selected = score(group, from, from.plusDays(week ? 7 : 1));
            if (selected.total > 0) scores.add(selected);
            var monthly = score(group, day.withDayOfMonth(1), day.withDayOfMonth(1).plusMonths(1));
            if (monthly.total >= 5) month.add(monthly);
        }
        var ties = Comparator.comparingInt(Score::total).reversed()
                .thenComparing(Comparator.comparingDouble(Score::average).reversed()).thenComparingLong(Score::player);
        var order = Comparator.comparingDouble(Score::rate).reversed().thenComparing(ties);
        scores.sort(order);
        return new WeatherBoard(rows, scores, month.stream().min(order).orElse(null),
                month.stream().min(Comparator.comparingDouble(Score::rate).thenComparing(ties)).orElse(null));
    }

    private static Score score(List<Forecast> rows, LocalDate from, LocalDate until) {
        int total = 0, hits = 0, reverse = 0, streak = 0, wins = 0, losses = 0;
        double sum = 0;
        for (var row : rows) {
            streak = row.hit ? Math.max(0, streak) + 1 : Math.min(0, streak) - 1;
            wins = Math.max(wins, streak);
            losses = Math.max(losses, -streak);
            var date = row.finishedAt.toLocalDate();
            if (date.isBefore(from) || !date.isBefore(until)) continue;
            total++;
            if (row.hit) hits++;
            if (!row.hit || row.excess == 0) reverse++;
            sum += row.excess;
        }
        var first = rows.getFirst();
        return new Score(first.player, first.name, first.proxy, total, hits, reverse,
                streak, wins, losses, total == 0 ? 0 : sum / total);
    }
}
