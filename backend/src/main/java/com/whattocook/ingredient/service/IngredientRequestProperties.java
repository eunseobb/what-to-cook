package com.whattocook.ingredient.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 재료 추가 요청의 사용자별 한도.
 *
 * @param maxRequests window 동안 사용자 한 명이 보낼 수 있는 요청 수
 * @param window      한도를 세는 시간 창
 */
@ConfigurationProperties(prefix = "app.ingredient.request-rate-limit")
public record IngredientRequestProperties(int maxRequests, Duration window) {

    public IngredientRequestProperties {
        if (maxRequests < 1 || window == null || window.toMillis() < 1) {
            throw new IllegalArgumentException(
                    "app.ingredient.request-rate-limit.max-requests는 1 이상, window는 1ms 이상이어야 합니다.");
        }
    }
}
