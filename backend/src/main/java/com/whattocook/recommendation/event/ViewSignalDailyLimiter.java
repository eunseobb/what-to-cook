package com.whattocook.recommendation.event;

import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** 상세 조회(VIEW) 신호를 사용자·레시피별로 24시간에 한 번만 반영한다(F3-4). 새로고침으로 가중치를 부풀리지 못하게 한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ViewSignalDailyLimiter {

    static final Duration TTL = Duration.ofHours(24);
    private static final String KEY_PREFIX = "taste:view:";

    private final StringRedisTemplate redisTemplate;

    /** @return VIEW가 아니면 항상 true. VIEW면 24시간 안의 첫 조회일 때만 true, Redis 오류면 반영하지 않도록 false */
    public boolean shouldApply(TasteSignalEvent event) {
        if (event.signal() != TasteSignal.VIEW) {
            return true;
        }
        try {
            return Boolean.TRUE.equals(redisTemplate.opsForValue()
                    .setIfAbsent(KEY_PREFIX + event.userId() + ":" + event.recipeId(), "1", TTL));
        } catch (DataAccessException e) {
            log.warn("View taste signal skipped: daily limit check failed for user {} recipe {}",
                    event.userId(), event.recipeId(), e);
            return false;
        }
    }
}
