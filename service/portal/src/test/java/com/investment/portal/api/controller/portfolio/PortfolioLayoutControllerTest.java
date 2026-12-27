package com.investment.portal.api.controller.portfolio;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.investment.portal.api.controller.portfolio.PortfolioLayoutController.Card;
import com.investment.portal.api.controller.portfolio.PortfolioLayoutController.Layout;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PortfolioLayoutControllerTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final PortfolioLayoutController api = new PortfolioLayoutController(db, json);
    private final Layout layout = new Layout(12, List.of(
            new Card("summary", 0, 0, 12, 4, false), new Card("trend", 0, 4, 8, 10, false),
            new Card("allocation", 8, 4, 4, 10, false), new Card("stocks", 0, 14, 8, 16, false),
            new Card("history", 8, 14, 4, 16, false)));

    @Test void hiddenCardsRoundTripAndOldCardsRemainVisible() throws Exception {
        Card old = json.readValue("{\"i\":\"trend\",\"x\":0,\"y\":4,\"w\":8,\"h\":10}", Card.class);
        assertFalse(old.hidden());
        Card hidden = new Card("trend", 0, 4, 8, 10, true);
        assertEquals(hidden, json.readValue(json.writeValueAsString(hidden), Card.class));
    }

    @Test void acceptsOptionalDividendCardsWithoutAllowingDuplicatesOrMissingBaseCards() {
        var cards = new java.util.ArrayList<>(layout.cards());
        cards.add(new Card("dividends", 0, 30, 4, 11, false));
        assertTrue(new Layout(12, cards).valid());
        cards.add(new Card("monthlyDividends", 4, 30, 8, 11, true));
        assertTrue(new Layout(12, cards).valid());
        cards.add(cards.get(5));
        assertFalse(new Layout(12, cards).valid());
        cards.remove(7);
        cards.remove(0);
        assertFalse(new Layout(12, cards).valid());
    }

    @Test void acceptsSplitCardsAlongsideLegacyLayout() {
        var cards = new java.util.ArrayList<>(layout.cards());
        for (String id : List.of("stockAllocation", "currencyAllocation", "stockDetail", "dividends", "monthlyDividends")) {
            cards.add(new Card(id, 0, cards.size() * 10, 4, 10, false));
        }
        assertTrue(new Layout(12, cards).valid());
        cards.add(cards.get(5));
        assertFalse(new Layout(12, cards).valid());
    }

    @Test void rejectsInvalidLayoutBeforeWriting() throws Exception {
        assertTrue(layout.valid());
        assertFalse(new Layout(2, layout.cards()).valid());
        assertEquals(400, api.save("alice", 1L, new Layout(12, List.of()), false).getStatusCode().value());
        verifyNoInteractions(db);
    }

    @Test void unknownOwnerCannotReadOrUpdate() throws Exception {
        assertEquals(404, api.get("bob", 1L).getStatusCode().value());
        assertEquals(404, api.save("bob", 1L, layout, false).getStatusCode().value());
        String value = json.writeValueAsString(layout);
        verify(db).update(contains("BINARY p.user_id=BINARY ?"), eq(value), eq(1L), eq("bob"), eq(value));
    }

    @Test void importReturnsExistingLayoutWithoutReplacingIt() throws Exception {
        String value = json.writeValueAsString(layout);
        when(db.queryForList(contains("BINARY p.user_id=BINARY ?"), eq(String.class), eq(1L), eq("alice")))
                .thenReturn(List.of(value));
        var result = api.save("alice", 1L, layout, true);
        assertEquals(layout, json.treeToValue(json.valueToTree(result.getBody()).get("data"), Layout.class));
        verify(db).update(contains("layout_json=layout_json"), eq(value), eq(1L), eq("alice"));
    }
}
