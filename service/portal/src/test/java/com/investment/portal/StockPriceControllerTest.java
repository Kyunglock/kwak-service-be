package com.investment.portal;

import com.investment.portal.api.controller.stock.StockPriceController;
import com.investment.portal.application.service.stock.StockPriceQueryService;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class StockPriceControllerTest {
    @Test void longHistoryOnlyForOneCode() {
        var query = mock(StockPriceQueryService.class);
        var controller = new StockPriceController(null, query);
        var one = List.of("SPY");
        var two = List.of("SPY", "QQQ");
        assertEquals(400, controller.history(two, 20).getStatusCode().value());
        assertEquals(400, controller.history(one, 21).getStatusCode().value());
        assertEquals(400, controller.history(one, 0).getStatusCode().value());
        verifyNoInteractions(query);
        assertEquals(200, controller.history(one, 20).getStatusCode().value());
        verify(query).chartPrices(one, 20);
        assertEquals(200, controller.history(two, 1).getStatusCode().value());
    }
}