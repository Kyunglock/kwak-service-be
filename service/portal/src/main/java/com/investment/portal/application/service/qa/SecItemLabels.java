package com.investment.portal.application.service.qa;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 8-K 항목 번호와 사건 유형의 한국어 이름.
 *
 * <p>항목 번호와 사건 유형은 collector 가 수집 때 붙인다(collector 의 {@code sec_filings/items.py}).
 * 이름도 그쪽과 같게 둔다. 사건 유형의 묶음은 이 프로젝트가 정한 것이지 SEC 의 분류가 아니다.
 */
final class SecItemLabels {

    private SecItemLabels() {}

    private static final Map<String, String> ITEMS = Map.ofEntries(
            Map.entry("1.01", "중요 계약 체결"),
            Map.entry("1.02", "중요 계약 종료"),
            Map.entry("1.03", "파산·법정관리"),
            Map.entry("1.04", "광산 안전 관련 보고"),
            Map.entry("1.05", "중대한 사이버보안 사고"),
            Map.entry("2.01", "자산 인수·처분 완료"),
            Map.entry("2.02", "실적 발표"),
            Map.entry("2.03", "채무 발생"),
            Map.entry("2.04", "채무 조기상환 사유 발생"),
            Map.entry("2.05", "구조조정·사업 철수 비용"),
            Map.entry("2.06", "중대한 자산 손상"),
            Map.entry("3.01", "상장 폐지·상장 요건 미달 통지"),
            Map.entry("3.02", "미등록 주식 발행"),
            Map.entry("3.03", "주주 권리 변경"),
            Map.entry("4.01", "감사인 변경"),
            Map.entry("4.02", "기존 재무제표 신뢰 불가"),
            Map.entry("5.01", "지배권 변동"),
            Map.entry("5.02", "임원·이사 선임·퇴임"),
            Map.entry("5.03", "정관 변경·결산기 변경"),
            Map.entry("5.04", "임직원 복지 계획 거래 일시 중단"),
            Map.entry("5.05", "윤리강령 변경·면제"),
            Map.entry("5.07", "주주총회 표결 결과"),
            Map.entry("5.08", "주주의 이사 후보 추천"),
            Map.entry("7.01", "공정공시(Regulation FD)"),
            Map.entry("8.01", "기타 중요 사항"),
            Map.entry("9.01", "재무제표·첨부 문서"));

    private static final Map<String, String> EVENT_TYPES = Map.of(
            "RISK", "위험 신호",
            "EARNINGS", "실적 발표",
            "MNA", "인수합병·지배권 변동",
            "MANAGEMENT", "경영진 변동",
            "RESTRUCTURING", "구조조정",
            "AGREEMENT", "중요 계약",
            "FINANCING", "자금 조달",
            "GOVERNANCE", "지배구조",
            "DISCLOSURE", "공정공시·기타");

    /** "2.02,9.01" → "실적 발표, 재무제표·첨부 문서". 아는 항목이 없으면 사건 유형 이름, 그것도 없으면 "기타". */
    static String describe(String rawItems, String eventType) {
        Set<String> names = new LinkedHashSet<>();
        for (String item : parse(rawItems)) {
            String name = ITEMS.get(item);
            if (name != null) {
                names.add(name);
            }
        }
        if (!names.isEmpty()) {
            return String.join(", ", names);
        }
        return EVENT_TYPES.getOrDefault(eventType == null ? "" : eventType, "기타");
    }

    static List<String> parse(String rawItems) {
        List<String> items = new ArrayList<>();
        if (rawItems == null) {
            return items;
        }
        for (String part : rawItems.split(",")) {
            String item = part.trim();
            if (!item.isEmpty()) {
                items.add(item);
            }
        }
        return items;
    }
}
