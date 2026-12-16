package com.whattocook.recipe.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param detailTtl  레시피 상세 캐시 보관 시간. 변경 시 바로 지우므로 지우기 실패에 대비한 상한이다.
 * @param popularTtl 인기 목록 첫 페이지 캐시 보관 시간. 지우지 않으므로 좋아요·삭제·숨김이 최대 이만큼 늦게 보인다.
 */
@ConfigurationProperties(prefix = "app.recipe-cache")
public record RecipeCacheProperties(Duration detailTtl, Duration popularTtl) {

    public RecipeCacheProperties {
        if (detailTtl == null || detailTtl.toSeconds() < 1) {
            throw new IllegalArgumentException("app.recipe-cache.detail-ttl은 1초 이상이어야 합니다: " + detailTtl);
        }
        if (popularTtl == null || popularTtl.toSeconds() < 1) {
            throw new IllegalArgumentException("app.recipe-cache.popular-ttl은 1초 이상이어야 합니다: " + popularTtl);
        }
    }
}
