package com.whattocook.ai.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 레시피 생성 작업 설정.
 *
 * @param poolSize      LLM 호출 전용 스레드 수. 요청 스레드·DB 커넥션과 격리해 LLM 지연이 다른 API로 번지지 않게 한다.
 * @param queueCapacity 스레드가 모두 바쁠 때 대기시킬 작업 수. 넘치면 429로 거절한다.
 * @param queueTimeout  대기열에서 기다릴 수 있는 최대 시간. 넘으면 LLM을 부르지 않고 타임아웃(AI004)으로 끝낸다.
 *                      TimeLimiter는 LLM 호출만 재므로, 이 값으로 대기열 대기까지 포함한 전체 대기 시간을 묶는다.
 * @param jobTtl        폴링용 작업 상태를 Redis에 보관하는 시간
 * @param inFlightTtl   같은 재료 집합의 생성 작업을 하나로 묶는 Redis 락의 최대 유지 시간. 생성이 끝나면 바로 풀고,
 *                      인스턴스가 죽어 못 풀었을 때만 이 시간 뒤 풀린다. 대기열 대기와 LLM 호출(재시도 포함)을 덮게 둔다.
 * @param rateLimit     사용자별 LLM 호출 한도 (캐시 히트는 세지 않는다)
 */
@ConfigurationProperties(prefix = "app.ai")
public record AiRecipeProperties(int poolSize, int queueCapacity, Duration queueTimeout, Duration jobTtl, Duration inFlightTtl,
                                 RateLimit rateLimit) {

    public AiRecipeProperties {
        if (poolSize < 1 || queueCapacity < 0) {
            throw new IllegalArgumentException("app.ai.pool-size는 1 이상, queue-capacity는 0 이상이어야 합니다.");
        }
        if (queueTimeout == null || queueTimeout.toMillis() < 1) {
            throw new IllegalArgumentException("app.ai.queue-timeout은 1ms 이상이어야 합니다: " + queueTimeout);
        }
        if (jobTtl == null || jobTtl.isNegative() || jobTtl.isZero()) {
            throw new IllegalArgumentException("app.ai.job-ttl은 0보다 커야 합니다: " + jobTtl);
        }
        if (inFlightTtl == null || inFlightTtl.toMillis() < 1) {
            throw new IllegalArgumentException("app.ai.in-flight-ttl은 1ms 이상이어야 합니다: " + inFlightTtl);
        }
        if (rateLimit == null) {
            throw new IllegalArgumentException("app.ai.rate-limit이 필요합니다.");
        }
    }

    /**
     * @param maxRequests window 동안 사용자 한 명이 LLM 생성을 요청할 수 있는 횟수
     * @param window      한도를 세는 시간 창
     */
    public record RateLimit(int maxRequests, Duration window) {

        public RateLimit {
            if (maxRequests < 1 || window == null || window.toMillis() < 1) {
                throw new IllegalArgumentException("app.ai.rate-limit.max-requests는 1 이상, window는 1ms 이상이어야 합니다.");
            }
        }
    }
}
