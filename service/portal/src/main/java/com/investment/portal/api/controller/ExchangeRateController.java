package com.investment.portal.api.controller;

import com.investment.portal.application.service.insight.ExchangeRateService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class ExchangeRateController {
    private final ExchangeRateService rates;

    @GetMapping("/api/v1/exchange-rates/latest")
    public ResponseEntity<ExchangeRateService.Quote> latest() {
        return rates.latest().map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }
}
