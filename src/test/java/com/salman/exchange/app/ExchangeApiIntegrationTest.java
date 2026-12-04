package com.salman.exchange.app;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"exchange.simulator.enabled=false", "exchange.journal-path="})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ExchangeApiIntegrationTest {

    @Autowired
    private MockMvc mvc;

    private String order(String trader, String side, String type, String price, int qty) {
        String priceJson = price == null ? "null" : "\"" + price + "\"";
        return """
                {"traderId":"%s","symbol":"SALX","side":"%s","type":"%s","price":%s,"quantity":%d}
                """.formatted(trader, side, type, priceJson, qty);
    }

    @Test
    void crossingOrdersTradeAndShowUpInMarketData() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                        .content(order("alice", "SELL", "LIMIT", "125.10", 300)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("NEW"))
                .andExpect(jsonPath("$.orderId").value(1));

        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                        .content(order("bob", "BUY", "LIMIT", "125.50", 100)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FILLED"))
                .andExpect(jsonPath("$.trades", hasSize(1)))
                .andExpect(jsonPath("$.trades[0].price").value(125.10))
                .andExpect(jsonPath("$.trades[0].quantity").value(100));

        mvc.perform(get("/api/book/SALX"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asks[0].price").value(125.10))
                .andExpect(jsonPath("$.asks[0].quantity").value(200))
                .andExpect(jsonPath("$.lastPrice").value(125.10));

        mvc.perform(get("/api/trades/SALX"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].aggressor").value("BUY"));

        mvc.perform(get("/api/tickers"))
                .andExpect(jsonPath("$[?(@.symbol=='SALX')].volume").value(100));

        mvc.perform(get("/api/stats"))
                .andExpect(jsonPath("$.ordersAccepted").value(2))
                .andExpect(jsonPath("$.trades").value(1));
    }

    @Test
    void marketOrderWithNoLiquidityIsCancelledNotRested() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                        .content(order("carol", "BUY", "MARKET", null, 50)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.timeInForce").value("IOC"))
                .andExpect(jsonPath("$.filledQuantity").value(0));
    }

    @Test
    void ordersOutsideThePriceCollarAreRejected() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                        .content(order("dave", "BUY", "LIMIT", "200.00", 10)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status").value("REJECTED"));
    }

    @Test
    void invalidRequestsGetClearErrors() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                        .content(order("bad id!", "BUY", "LIMIT", "125.00", 0)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details", hasSize(2)));

        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                        .content(order("erin", "BUY", "LIMIT", "125.001", 10)))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                        .content(order("erin", "BUY", "LIMIT", null, 10)))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/book/NOPE")).andExpect(status().isNotFound());
    }

    @Test
    void tradersCanListAndCancelOnlyTheirOwnOrders() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                .content(order("frank", "BUY", "LIMIT", "124.00", 40))).andExpect(status().isCreated());

        mvc.perform(get("/api/orders").param("traderId", "frank"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].remainingQuantity").value(40));

        mvc.perform(delete("/api/orders/SALX/1").param("traderId", "mallory")).andExpect(status().isNotFound());
        mvc.perform(delete("/api/orders/SALX/1").param("traderId", "frank"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(get("/api/orders").param("traderId", "frank")).andExpect(jsonPath("$", hasSize(0)));
    }
}
