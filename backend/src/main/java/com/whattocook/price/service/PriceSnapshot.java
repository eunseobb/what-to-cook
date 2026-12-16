package com.whattocook.price.service;

import com.whattocook.price.domain.PriceSource;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 재료의 최신 기준 단위당 가격. Redis 캐시와 DB 어느 쪽에서 읽어도 같은 모양이다. */
public record PriceSnapshot(BigDecimal pricePerBaseUnit, PriceSource source, LocalDateTime referencedAt) {
}
