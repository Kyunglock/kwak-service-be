package com.investment.portal.application.service.qa;

import com.investment.portal.application.service.trade.StockResolver;
import com.investment.portal.domain.repository.stock.StockAliasMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 질문 속 종목 표현을 종목 마스터 → 사용자가 확인한 별칭 순으로 확정한다.
 *
 * <p>마스터를 먼저 보므로 별칭이 정식 종목명을 가로챌 수 없다. 별칭은 사용자가 맞다고
 * 답한 것만 저장한다 — 마스터로는 티커가 있는지만 알 수 있고, "애플사"가 정말 AAPL 을
 * 뜻하는지는 확인할 수 없기 때문이다.
 *
 * <p>별칭은 부가 기능이라 테이블 조회·저장이 실패해도 질문 답변은 계속한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StockAliasService {

    static final String SOURCE_USER = "USER";

    /** 두 글자 이상 남을 때만 끝 조사를 뗀다. */
    private static final Pattern PARTICLE = Pattern.compile("(?<=\\S{2})(?:은|는|이|가|을|를|의|도|만)$");

    private final StockResolver stockResolver;
    private final StockAliasMapper stockAliasMapper;

    StockResolver.Resolution resolve(String userId, String name) {
        StockResolver.Resolution raw = resolveOne(userId, name);
        if (raw.isResolved() || name == null) {
            return raw;
        }
        // 조사로 끝나는 실제 종목명도 있으므로 원래 표기로 못 찾았을 때만 떼어 본다
        String stripped = stripParticle(name);
        if (stripped.equals(name.strip())) {
            return raw;
        }
        StockResolver.Resolution retried = resolveOne(userId, stripped);
        return retried.isResolved() || !retried.candidates().isEmpty() ? retried : raw;
    }

    private StockResolver.Resolution resolveOne(String userId, String name) {
        StockResolver.Resolution master = stockResolver.resolve(name, null);
        if (master.isResolved() || name == null || name.isBlank()) {
            return master;
        }
        try {
            // 상장폐지 등으로 마스터에서 빠진 종목이면 별칭도 쓰지 않는다
            return stockAliasMapper.findStockCd(userId, key(name))
                    .map(stockCd -> stockResolver.resolve(null, stockCd))
                    .filter(StockResolver.Resolution::isResolved)
                    .orElse(master);
        } catch (DataAccessException e) {
            log.warn("종목 별칭 조회 실패, 종목 마스터 결과 사용 ({})", e.getClass().getSimpleName());
            return master;
        }
    }

    /** 사용자가 맞다고 답한 별칭을 저장한다. stockCd 는 마스터에서 확인된 정식 티커여야 한다. */
    void remember(String userId, String name, String stockCd) {
        if (name == null || name.isBlank()) {
            return;
        }
        try {
            stockAliasMapper.upsert(userId, key(stripParticle(name)), stockCd, SOURCE_USER);
        } catch (DataAccessException e) {
            log.warn("종목 별칭 저장 실패 ({})", e.getClass().getSimpleName());
        }
    }

    static String stripParticle(String name) {
        return PARTICLE.matcher(name.strip()).replaceFirst("");
    }

    private static String key(String name) {
        return name.strip().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }
}
