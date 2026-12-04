package com.salman.exchange.app.api;

import com.salman.exchange.app.api.Dtos.OrderResponse;
import com.salman.exchange.app.api.Dtos.PlaceOrderRequest;
import com.salman.exchange.engine.MatchResult;
import com.salman.exchange.engine.OrderRequest;
import com.salman.exchange.engine.OrderType;
import com.salman.exchange.engine.SequencedEngine;
import com.salman.exchange.engine.TimeInForce;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders")
public class OrderController {

    private final SequencedEngine engine;

    public OrderController(SequencedEngine engine) {
        this.engine = engine;
    }

    @PostMapping
    @Operation(summary = "Place an order",
            description = "201 if accepted (it may have traded, rested, or been cancelled by IOC/FOK rules); "
                    + "422 if rejected by pre-trade checks")
    public ResponseEntity<OrderResponse> place(@Valid @RequestBody PlaceOrderRequest body) {
        if (body.type() == OrderType.LIMIT && body.price() == null) {
            throw new InvalidOrderException("A limit order needs a price");
        }
        TimeInForce tif = body.timeInForce() != null ? body.timeInForce()
                : body.type() == OrderType.MARKET ? TimeInForce.IOC : TimeInForce.GTC;
        long priceTicks = body.type() == OrderType.MARKET ? 0 : Prices.toTicks(body.price());

        MatchResult result = Await.result(engine.submit(new OrderRequest(body.traderId(), body.symbol(), body.side(),
                body.type(), tif, priceTicks, body.quantity())));
        HttpStatus status = result.accepted() ? HttpStatus.CREATED : HttpStatus.UNPROCESSABLE_ENTITY;
        return ResponseEntity.status(status).body(OrderResponse.of(result));
    }

    @DeleteMapping("/{symbol}/{orderId}")
    @Operation(summary = "Cancel a resting order", description = "404 if it is not open or does not belong to the trader")
    public ResponseEntity<OrderResponse> cancel(@PathVariable String symbol, @PathVariable long orderId,
                                                @RequestParam String traderId) {
        return Await.result(engine.cancel(symbol, orderId, traderId))
                .map(o -> ResponseEntity.ok(OrderResponse.of(o, "Cancelled by trader", List.of())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping
    @Operation(summary = "A trader's open orders")
    public List<OrderResponse> open(@RequestParam String traderId) {
        return Await.result(engine.openOrders(traderId)).stream()
                .map(o -> OrderResponse.of(o, null, List.of()))
                .toList();
    }
}
