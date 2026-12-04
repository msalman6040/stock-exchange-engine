package com.salman.exchange.app.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import org.springframework.context.annotation.Configuration;

@Configuration
@OpenAPIDefinition(info = @Info(title = "SalX Exchange API", version = "1.0",
        description = "Order entry and market data for a price-time priority matching engine"))
public class OpenApiConfig {
}
