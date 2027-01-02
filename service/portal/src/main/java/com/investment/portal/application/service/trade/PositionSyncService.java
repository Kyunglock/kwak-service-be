package com.investment.portal.application.service.trade;

import com.investment.portal.application.dto.history.transaction.TransactionHistoryAddRequest;
import com.investment.portal.application.dto.history.transaction.TransactionHistoryResponse;
import com.investment.portal.application.dto.trade.*;
import com.investment.portal.application.service.history.TransactionHistoryService;
import com.investment.portal.domain.repository.portfolio.PortfolioItemMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class PositionSyncService {
    private final PortfolioItemMapper holdings;
    private final StockResolver resolver;
    private final TradeDraftStore drafts;
    private final TransactionHistoryService history;

    private static final String NUMBER = "([0-9]+(?:,[0-9]{3})*(?:[.][0-9]+)?)";
    private static final Pattern SHARES = Pattern.compile("(?<![0-9.,-])" + NUMBER + "주(?!일)");
    private static final Pattern AVG = Pattern.compile("(?:(?:매입|매수)?평균(?:매입|매수)?(?:단가|가격|가)?|평단가?)(?:는|은|이|가|:|=)?[$₩]?" + NUMBER);
    private static final Pattern DATE = Pattern.compile("(?:([0-9]{4})[년./-])?([0-9]{1,2})[월/-]([0-9]{1,2})일?");
    private static final Pattern STATE = Pattern.compile("주(?:를|가|는)?(?:보유|가지고있|갖고있|들고있|남았|남아)|맞춰|맞추|동기화|싱크|잔고|잔량|보유수량");

    static boolean matches(String text) {
        String s = text.replaceAll("\\s+", "");
        return SHARES.matcher(s).find() && (STATE.matcher(s).find()
                || ((s.contains("현재") || s.contains("보유")) && (s.contains("평단") || s.contains("평균"))));
    }

    public record Sync(String code, String currency, BigDecimal before, BigDecimal average,
                       BigDecimal delta, BigDecimal estimatedPrice) {}

    private TradeDraftResponse stop(Long id, String notice) {
        return new TradeDraftResponse("", id, List.of(), 0, 0, notice, true);
    }

    TradeDraftResponse preview(String user, Long id, String text, LocalDate today) {
        String s = text.replaceAll("\\s+", "");
        var shares = SHARES.matcher(s);
        if (!shares.find()) return stop(id, "최종 보유 수량을 알려 주세요.");
        BigDecimal target = number(shares.group(1));
        String prefix = s.substring(0, shares.start());
        if (shares.find()) return stop(id, "한 번에 한 종목의 최종 보유 수량만 알려 주세요.");
        var avg = AVG.matcher(s);
        BigDecimal goal = avg.find() ? number(avg.group(1)) : null;
        if (goal != null && s.substring(avg.end()).matches("^[0-9천만억백십].*"))
            return stop(id, "평단가는 만원 등의 단위를 풀어 숫자로 입력해 주세요.");
        if (goal != null && (goal.signum() <= 0 || avg.find()))
            return stop(id, "최종 평단가를 양수로 하나만 알려 주세요.");

        LocalDate date = null;
        var dates = DATE.matcher(s);
        if (dates.find()) {
            try {
                int year = dates.group(1) == null ? today.getYear() : Integer.parseInt(dates.group(1));
                date = LocalDate.of(year, Integer.parseInt(dates.group(2)), Integer.parseInt(dates.group(3)));
                if (dates.group(1) == null && date.isAfter(today)) date = date.minusYears(1);
                if (date.isAfter(today) || dates.find()) return stop(id, "과거 또는 오늘의 거래일을 하나만 알려 주세요.");
            } catch (DateTimeException e) {
                return stop(id, "거래일을 확인해 주세요.");
            }
        } else if (s.contains("어제")) date = today.minusDays(1);
        else if (s.contains("오늘")) date = today;

        String name = DATE.matcher(prefix).replaceAll("").replaceAll("현재|지금|내계좌에?서?|제계좌에?서?|잔고|보유수량|보유|주식|총|오늘|어제|[:,]", "")
                .replaceFirst("(?:을|를|은|는)$", "");
        String ticker = switch (name.toUpperCase(java.util.Locale.ROOT)) {
            case "구글알파벳A", "구글A", "알파벳A", "구글" -> "GOOGL";
            case "구글알파벳C", "구글C", "알파벳C" -> "GOOG";
            default -> null;
        };
        var stock = resolver.resolve(name, ticker);
        if (!stock.isResolved()) return stop(id, "종목을 확인할 수 없어요. ‘GOOGL 152주 보유 평단 274달러’처럼 티커로 입력해 주세요.");
        var preview = calculate(id, 1, stock, name, target, goal, date, s);
        if (preview.row() == null) return stop(id, preview.notice());
        String draftId = UUID.randomUUID().toString();
        drafts.saveSync(draftId, user, id, preview.sync());
        boolean ready = preview.row().ready();
        return new TradeDraftResponse(draftId, id, List.of(preview.row()), ready ? 1 : 0, ready ? 0 : 1, preview.notice(), true);
    }

    private record Preview(TradeDraftItem row, Sync sync, String notice) {}

    private StockResolver.Resolution resolvePosition(TradeExtractionParser.Position pos) {
        var unknown = StockResolver.Resolution.unresolved(List.of());
        if (pos.ticker() == null && pos.name() == null) return unknown;
        var byTicker = pos.ticker() == null ? null : resolver.resolve(null, pos.ticker());
        if (byTicker != null && !byTicker.isResolved()) return unknown;
        if (pos.name() == null) return byTicker;
        String alias = switch (pos.name().replace(" ", "").toUpperCase(java.util.Locale.ROOT)) {
            case "구글알파벳A", "구글A", "알파벳A" -> "GOOGL";
            case "구글알파벳C", "구글C", "알파벳C" -> "GOOG";
            default -> null;
        };
        var byName = resolver.resolve(pos.name(), alias);
        if (byTicker == null) return byName;
        if (byName.isResolved() && !byName.stockCd().equals(byTicker.stockCd())) return unknown;
        return byTicker;
    }

    TradeDraftResponse batch(String user, Long id, List<TradeExtractionParser.Position> positions) {
        if (positions.isEmpty()) return stop(id, "잔고 표를 읽지 못했어요. 종목명·보유수량·평단·통화가 보이도록 50행 이하로 잘라 주세요.");
        List<StockResolver.Resolution> resolved = new ArrayList<>();
        Map<String, Integer> counts = new HashMap<>();
        for (var pos : positions) {
            var stock = resolvePosition(pos);
            resolved.add(stock);
            if (stock.isResolved()) counts.merge(stock.stockCd(), 1, Integer::sum);
        }
        List<TradeDraftItem> rows = new ArrayList<>();
        Map<Integer, Sync> snapshots = new HashMap<>();
        Map<Integer, String> details = new HashMap<>();
        List<String> skipped = new ArrayList<>();
        for (int i = 0; i < positions.size(); i++) {
            var pos = positions.get(i);
            var stock = resolved.get(i);
            int line = i + 1;
            String code = stock.stockCd();
            if (!stock.isResolved()) {
                skipped.add(line + "행 · 종목 확인 필요");
            } else if (counts.get(code) > 1) {
                skipped.add(code + " · 중복 행");
            } else if (pos.qty() == null || pos.qty().signum() <= 0 || pos.average() == null
                    || pos.average().signum() <= 0 || !("USD".equals(pos.currency()) || "KRW".equals(pos.currency()))) {
                skipped.add(code + " · 보유 수량, 평단 또는 통화 확인 필요");
            } else {
                var preview = calculate(id, line, stock, pos.name() == null ? code : pos.name(),
                        pos.qty(), pos.average(), null, pos.currency());
                if (preview.row() == null) {
                    skipped.add(code + " · " + preview.notice().replaceFirst("^" + Pattern.quote(code) + " ", ""));
                    continue;
                }
                rows.add(preview.row());
                snapshots.put(line, preview.sync());
                details.put(line, preview.notice().replace("계좌 동기화 · ", ""));
            }
        }
        String notice = "잔고 " + positions.size() + "행 중 동기화 후보 " + rows.size() + "건입니다. "
                + "캡처에 없는 종목은 유지합니다."
                + (skipped.isEmpty() ? "" : "\n제외한 항목\n" + String.join("\n", skipped));
        if (rows.isEmpty()) return stop(id, notice);
        String draftId = UUID.randomUUID().toString();
        drafts.store(draftId, new TradeDraftStore.Draft(user, id, null, snapshots));
        return new TradeDraftResponse(draftId, id, rows, 0, rows.size(), notice, true, details);
    }

    private Preview calculate(Long id, int line, StockResolver.Resolution stock, String name,
                              BigDecimal target, BigDecimal goal, LocalDate date, String s) {
        String code = stock.stockCd();
        var item = holdings.findByPortfolioIdAndStockCd(id, code);
        BigDecimal before = item == null ? BigDecimal.ZERO : item.getHoldQty();
        BigDecimal average = item == null ? BigDecimal.ZERO : item.getBuyPrice();
        String currency = item == null ? (code.matches("[0-9]{6}[.](KS|KQ|KX)") ? "KRW" : "USD") : item.getCurrency();
        if ((s.matches("(?i).*(달러|USD|[$]).*") && !"USD".equals(currency))
                || (s.matches("(?i).*(원|KRW|₩).*") && !"KRW".equals(currency)))
            return new Preview(null, null, code + "의 거래 통화는 " + currency + "입니다. 평단가 통화를 확인해 주세요.");
        BigDecimal delta = target.subtract(before);
        boolean buy = delta.signum() > 0;
        if (!buy && goal != null && average.compareTo(goal) != 0)
            return new Preview(null, null, "기존 평단 " + fmt(average) + " " + currency + "은 매도해도 바뀌지 않아요. 기존 거래 내역을 확인해 주세요.");
        if (delta.signum() == 0) return new Preview(null, null, code + " 보유 수량이 이미 " + fmt(target) + "주와 일치해요. 추가할 거래가 없어요.");
        BigDecimal price = null;
        if (buy) {
            if (goal == null) return new Preview(null, null, "추가 매수 단가를 계산하려면 최종 보유 수량과 평단가를 함께 알려 주세요.");
            price = target.multiply(goal).subtract(before.multiply(average)).divide(delta, 4, RoundingMode.HALF_UP);
            if (price.signum() <= 0) return new Preview(null, null, "추가 매수만으로 해당 평단가를 맞출 수 없어요. 기존 거래 내역을 확인해 주세요.");
        }
        var sync = new Sync(code, currency, before, average, delta, price);
        String issue = (date == null ? "거래일을 입력해 주세요. " : "") + (buy ? "" : "실제 매도 단가를 입력해 주세요.");
        boolean ready = issue.isEmpty();
        var row = new TradeDraftItem(line, name, code, stock.stockNm(), buy ? "BUY" : "SELL", date,
                delta.abs(), price, currency, ready ? "READY" : "NEEDS_INPUT", ready ? null : issue, List.of());
        String notice = "계좌 동기화 · " + code + " " + fmt(before) + "주 → " + fmt(target) + "주 · 평단 "
                + (before.signum() == 0 ? "없음" : fmt(average)) + " → " + (target.signum() == 0 ? "없음" : fmt(buy ? goal : average))
                + " " + currency + ". " + fmt(delta.abs()) + (buy ? "주 추가 매수 단가는 평단에서 역산한 추정값입니다." : "주 매도 기록을 확인해 주세요.");
        return new Preview(row, sync, notice);
    }

    private static BigDecimal number(String n) { return new BigDecimal(n.replace(",", "")); }
    private static String fmt(BigDecimal n) { return n.stripTrailingZeros().toPlainString(); }

    @Transactional
    public TransactionHistoryResponse save(TransactionHistoryAddRequest request, Sync sync) {
        if (!sync.code().equals(request.stockCd()) || !sync.currency().equals(request.currency())
                || !request.transType().equals(sync.delta().signum() > 0 ? "BUY" : "SELL")
                || request.qty().compareTo(sync.delta().abs()) != 0
                || (sync.estimatedPrice() != null && request.price().compareTo(sync.estimatedPrice()) != 0))
            throw new IllegalArgumentException("동기화 조건이 달라졌어요. 잔고를 다시 입력해 주세요.");
        holdings.lockPortfolio(request.portfolioId());
        var item = holdings.findByPortfolioIdAndStockCd(request.portfolioId(), sync.code());
        if (item == null ? sync.before().signum() != 0 : item.getHoldQty().compareTo(sync.before()) != 0
                || item.getBuyPrice().compareTo(sync.average()) != 0 || !sync.currency().equals(item.getCurrency()))
            throw new IllegalArgumentException("보유 내역이 변경됐어요. 잔고를 다시 입력해 주세요.");
        return history.addTransaction(request);
    }
}
