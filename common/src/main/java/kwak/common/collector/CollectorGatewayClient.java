package kwak.common.collector;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * portal → collector(:8000) 내부 API 호출 클라이언트. X-System-Key 로 인증.
 *
 * <p>{@link kwak.common.ai.AiGatewayClient}와 대칭 위치·구조다. collector 는 원래
 * n8n이 {@code COLLECTOR_URI}로 호출하던 대상인데, 이 클라이언트가 portal에서
 * collector로 가는 첫 직접 호출 경로다 — 지금까지 portal의 "collector" 언급은
 * 전부 "collector가 적재한 DB"를 가리켰을 뿐, HTTP 호출은 없었다.
 */
@Component
public class CollectorGatewayClient {

    /** 온디맨드 크롤링으로 찾은 기사 한 건. */
    public record CrawledArticle(String title, String source, String url, String snippet, String publishedAt) {}

    /** 온디맨드 크롤링 결과. found=false 면 articles 는 빈 목록. */
    public record CrawlResult(boolean found, List<CrawledArticle> articles, int savedCount) {}

    /**
     * 뉴스·공시 검색 조건 (collector {@code POST /internal/search}).
     * query 가 비면 조건에 맞는 것을 최신순으로, 있으면 질문과 가까운 순으로 돌려준다.
     * 날짜는 KST, 양끝 포함. eventTypes 는 공시에만 걸린다.
     */
    public record SearchRequest(String query, List<String> kinds, List<String> tickers,
                                LocalDate dateFrom, LocalDate dateTo, List<String> eventTypes, int limit) {}

    /**
     * 검색 결과 한 건. kind 는 NEWS | FILING. publishedAt 은 기사면 KST ISO 시각
     * (2026-12-18T06:30:00+09:00), 공시면 접수일(2026-12-17). score 는 조건만으로 찾으면 null.
     */
    public record SearchHit(String kind, Long id, String title, String summary, String source, String url,
                            String publishedAt, List<String> tickers, String eventType, String form, Double score) {}

    // 질문 임베딩 한 번 + 벡터 검색이라 보통 1초 안쪽. 임베딩 모델이 내려가 있다가 올라오는 경우를 감안한다.
    private static final Duration SEARCH_TIMEOUT = Duration.ofSeconds(10);

    // 헤드리스 브라우저로 사이트 두 곳(Google News → Yahoo Finance)을 순서대로
    // 시도하므로 단발 API 호출보다 느리다. collector 쪽 사이트당 상한(15초) x 2에
    // 브라우저 기동 오버헤드를 더해 여유 있게 둔다.
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final WebClient webClient;
    private final String systemKey;

    public CollectorGatewayClient(
            @Value("${collector.base-url:http://localhost:8000}") String baseUrl,
            @Value("${system.api-key:}") String systemKey) {
        this.systemKey = systemKey;
        this.webClient = WebClient.builder().baseUrl(baseUrl).build();
    }

    /**
     * 특정 종목·날짜의 뉴스를 collector가 실시간으로 찾아오게 한다. collector가
     * 찾은 기사는 그쪽에서 이미 DB에 저장한 뒤, 같은 응답으로 내용을 돌려준다.
     *
     * @throws RuntimeException collector 호출 자체가 실패한 경우 (타임아웃 포함).
     *     호출부(MarketNewsLookupService)가 이를 "뉴스 없음"과 동일하게 흡수한다 —
     *     크롤러 장애가 가격 답변까지 막으면 안 된다.
     */
    @SuppressWarnings("unchecked")
    public CrawlResult crawlOnDemand(String stockName, String ticker, LocalDate targetDate) {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("stockName", stockName);
        body.put("ticker", ticker);
        body.put("targetDate", targetDate.toString());

        Map<String, Object> res = webClient.post()
                .uri("/internal/news/crawl-on-demand")
                .header("X-System-Key", systemKey)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(Map.class)
                .block(TIMEOUT);

        if (res == null) {
            return new CrawlResult(false, List.of(), 0);
        }

        List<Map<String, Object>> rawArticles = (List<Map<String, Object>>) res.getOrDefault("articles", List.of());
        List<CrawledArticle> articles = rawArticles.stream()
                .map(a -> new CrawledArticle(
                        String.valueOf(a.get("title")),
                        String.valueOf(a.get("source")),
                        String.valueOf(a.get("url")),
                        a.get("snippet") == null ? null : String.valueOf(a.get("snippet")),
                        a.get("publishedAt") == null ? null : String.valueOf(a.get("publishedAt"))))
                .toList();

        boolean found = Boolean.TRUE.equals(res.get("found"));
        int savedCount = res.get("savedCount") == null ? 0 : ((Number) res.get("savedCount")).intValue();
        return new CrawlResult(found, articles, savedCount);
    }

    /**
     * collector 에 쌓인 종목 뉴스·SEC 공시를 검색한다.
     *
     * @throws RuntimeException 호출 실패(타임아웃, collector 쪽 503 — 검색이 꺼졌거나 임베딩·벡터 저장소 장애).
     *     호출부가 "결과 없음"과 같게 흡수하고 대비 경로로 간다.
     */
    @SuppressWarnings("unchecked")
    public List<SearchHit> search(SearchRequest request) {
        Map<String, Object> body = new java.util.HashMap<>();
        if (request.query() != null && !request.query().isBlank()) {
            body.put("query", request.query());
        }
        body.put("kinds", request.kinds() == null ? List.of() : request.kinds());
        body.put("tickers", request.tickers() == null ? List.of() : request.tickers());
        body.put("eventTypes", request.eventTypes() == null ? List.of() : request.eventTypes());
        if (request.dateFrom() != null) {
            body.put("dateFrom", request.dateFrom().toString());
        }
        if (request.dateTo() != null) {
            body.put("dateTo", request.dateTo().toString());
        }
        body.put("limit", request.limit());

        Map<String, Object> res = webClient.post()
                .uri("/internal/search")
                .header("X-System-Key", systemKey)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(Map.class)
                .block(SEARCH_TIMEOUT);

        if (res == null) {
            return List.of();
        }
        List<Map<String, Object>> results = (List<Map<String, Object>>) res.getOrDefault("results", List.of());
        return results.stream().map(CollectorGatewayClient::toHit).toList();
    }

    public Map<String, String> commandHints(String userId, String text) {
        return webClient.post().uri("/internal/commands/search")
                .header("X-System-Key", systemKey)
                .bodyValue(Map.of("userId", userId, "text", text))
                .retrieve().bodyToMono(new org.springframework.core.ParameterizedTypeReference<Map<String, String>>() {})
                .block(SEARCH_TIMEOUT);
    }

    public void rememberCommand(String userId, String text, String intent) {
        webClient.post().uri("/internal/commands/remember")
                .header("X-System-Key", systemKey)
                .bodyValue(Map.of("userId", userId, "text", text, "intent", intent))
                .retrieve().toBodilessEntity().block(Duration.ofSeconds(3));
    }

    static SearchHit toHit(Map<String, Object> r) {
        return new SearchHit(
                str(r.get("kind")),
                r.get("id") instanceof Number n ? n.longValue() : null,
                str(r.get("title")),
                str(r.get("summary")),
                str(r.get("source")),
                str(r.get("url")),
                str(r.get("publishedAt")),
                r.get("tickers") instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of(),
                str(r.get("eventType")),
                str(r.get("form")),
                r.get("score") instanceof Number s ? s.doubleValue() : null);
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
