package com.investment.portal.api.controller.portfolio;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.investment.portal.api.controller.portfolio.BriefingHistoryController.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.LocalDate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BriefingHistoryControllerTest {
    final JdbcTemplate db = mock(JdbcTemplate.class);
    final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    final BriefingHistoryController api = new BriefingHistoryController(db, json);
    final LocalDate start = LocalDate.of(2026, 1, 1);
    final Snapshot snapshot = new Snapshot(start, start.plusDays(6),
            List.of(new Section("summary", "100 -> 110", "USD")),
            List.of(new PortfolioBriefingController.Article("ABC", "Title", "Source", "https://example.org", "2026-01-02")));

    @Test void preservesSnapshotAndChecksOwner() throws Exception {
        String value = json.writeValueAsString(snapshot);
        assertEquals(snapshot, json.readValue(value, Snapshot.class));
        assertEquals(404, api.save("bob", 1L, snapshot).getStatusCode().value());
        verify(db).update(contains("BINARY p.user_id=BINARY ?"), eq(value), eq(value), any(), eq(1L), eq("bob"));
    }

    @Test void acceptsAllTenCards() {
        var section = snapshot.sections().get(0);
        assertTrue(new Snapshot(start, start, java.util.Collections.nCopies(10, section), List.of()).valid());
        assertFalse(new Snapshot(start, start, java.util.Collections.nCopies(11, section), List.of()).valid());
    }

    @Test void rejectsInvalidPeriodsBeforeWriting() throws Exception {
        for (int days : new int[]{-1,90}) {
            var invalid = new Snapshot(start, start.plusDays(days), List.of(), List.of());
            assertEquals(400, api.save("alice", 1L, invalid).getStatusCode().value());
        }
        verifyNoInteractions(db);
    }
}
