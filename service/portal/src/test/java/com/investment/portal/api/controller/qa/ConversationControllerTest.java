package com.investment.portal.api.controller.qa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.investment.portal.application.dto.qa.MarketQuestionResponse.Source;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class ConversationControllerTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final ObjectMapper json = new ObjectMapper();
    private final ConversationController api = new ConversationController(db, json);
    private final UUID id = UUID.randomUUID();

    @Test void appendReadAndDeleteUseAuthenticatedOwner() throws Exception {
        var turn = new ConversationController.Turn("question", "answer", 1L, "AAPL", null, List.of(), null);
        String payload = json.writeValueAsString(turn);
        api.append("alice", id, turn);
        verify(db).update(contains("owner_id"), eq("alice"), eq(id.toString()), eq(payload));
        when(db.queryForList(contains("owner_id=? AND conversation_id=?"), eq(String.class),
                eq("alice"), eq(id.toString()))).thenReturn(List.of(payload));
        assertEquals(200, api.read("alice", id).getStatusCode().value());
        assertEquals(404, api.read("bob", id).getStatusCode().value());
        api.delete("bob", id);
        verify(db).update(contains("owner_id=? AND conversation_id=?"), eq("bob"), eq(id.toString()));
    }

    @Test void rejectsUnsafeSourceLinks() throws Exception {
        var link = new Source("NEWS", "title", null, "javascript:void(0)", null);
        var turn = new ConversationController.Turn("q", "a", null, null, null, List.of(link), null);
        assertEquals(400, api.append("alice", id, turn).getStatusCode().value());
        verifyNoInteractions(db);
    }

    @Test void feedbackIsScopedToOwnerConversationAndReply() throws Exception {
        UUID reply = UUID.randomUUID();
        assertEquals(404, api.feedback("bob", id, reply, ConversationController.Vote.DOWN).getStatusCode().value());
        verify(db).update(contains("owner_id=? AND conversation_id=?"), eq("DOWN"), eq("bob"),
                eq(id.toString()), eq(reply.toString()));
    }

    @Test void clientsCannotInjectApprovedRules() throws Exception {
        var turn = json.readValue("""
                {"question":"q","answer":"a","decision":"PORTFOLIO_OVERVIEW"}
                """, ConversationController.Turn.class);
        assertEquals(false, json.writeValueAsString(turn).contains("decision"));
    }
}
