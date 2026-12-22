package com.investment.portal.application.dto.qa;

import java.time.LocalDateTime;

public record HoldingNewsRow(String ticker, String name, String title, String snippet,
                             String source, String url, LocalDateTime publishedAt) {}
