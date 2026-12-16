package com.whattocook.price.client;

import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * 네이버 쇼핑 가격 수집 설정. Client ID/Secret은 환경변수(NAVER_CLIENT_ID, NAVER_CLIENT_SECRET)로만 넣는다.
 *
 * @param searchUri            쇼핑 검색 API 주소
 * @param display              재료마다 가져올 상위 상품 수 (API 최대 100)
 * @param maxIngredientsPerRun 한 번 실행에 수집할 재료 수 상한. 하루 2회 × 이 값이 일일 호출 한도 안이어야 한다.
 * @param requestInterval      API 호출 사이 간격 (초당 호출 한도 대비)
 * @param minSamples           필터를 통과한 상품이 이보다 적으면 중앙값을 믿지 않고 저장하지 않는다.
 * @param maxChangeRate        직전 값 대비 변동률이 이 값을 넘으면 저장을 보류한다 (0.5 = ±50%).
 */
@ConfigurationProperties(prefix = "app.price.naver")
public record NaverShoppingProperties(String clientId, String clientSecret, String searchUri, int display,
                                      int maxIngredientsPerRun, Duration requestInterval, int minSamples,
                                      BigDecimal maxChangeRate) {

    public boolean isConfigured() {
        return StringUtils.hasText(clientId) && StringUtils.hasText(clientSecret);
    }
}
