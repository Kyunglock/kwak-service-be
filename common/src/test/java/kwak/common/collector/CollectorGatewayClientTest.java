package kwak.common.collector;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CollectorGatewayClientTest {

    @Test
    void 검색_결과_한_건을_옮긴다() {
        Map<String, Object> raw = new HashMap<>();
        raw.put("kind", "NEWS");
        raw.put("id", 42);
        raw.put("title", "Apple unveils");
        raw.put("summary", "요약");
        raw.put("source", "Reuters");
        raw.put("url", "https://reuters.com/a");
        raw.put("publishedAt", "2026-12-18T06:30:00+09:00");
        raw.put("tickers", List.of("AAPL", "MSFT"));
        raw.put("score", 0.81);

        CollectorGatewayClient.SearchHit hit = CollectorGatewayClient.toHit(raw);

        assertThat(hit).isEqualTo(new CollectorGatewayClient.SearchHit("NEWS", 42L, "Apple unveils", "요약",
                "Reuters", "https://reuters.com/a", "2026-12-18T06:30:00+09:00", List.of("AAPL", "MSFT"),
                null, null, 0.81));
    }

    @Test
    void 빠진_값은_null_과_빈_목록으로() {
        CollectorGatewayClient.SearchHit hit = CollectorGatewayClient.toHit(Map.of("kind", "FILING", "title", "8-K"));

        assertThat(hit.id()).isNull();
        assertThat(hit.score()).isNull();
        assertThat(hit.tickers()).isEmpty();
        assertThat(hit.url()).isNull();
    }
}
