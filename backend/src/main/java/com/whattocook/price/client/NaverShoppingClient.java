package com.whattocook.price.client;

import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 네이버 쇼핑 검색 API(공식 API) 클라이언트. 쿠팡·마켓컬리·B마트 등은 약관상 자동 수집이 금지되어 쓰지 않는다.
 * 호출 실패는 RestClientException으로 그대로 던지고, 재료별로 건너뛰는 판단은 호출하는 쪽이 한다.
 */
@Component
public class NaverShoppingClient {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    private final RestClient restClient;
    private final NaverShoppingProperties properties;

    @Autowired
    public NaverShoppingClient(RestClient.Builder builder, NaverShoppingProperties properties) {
        this(builder.clone().requestFactory(requestFactory()).build(), properties);
    }

    NaverShoppingClient(RestClient restClient, NaverShoppingProperties properties) {
        this.restClient = restClient;
        this.properties = properties;
    }

    /** 정확도순 상위 display개 상품. */
    public List<NaverShoppingItem> search(String query) {
        SearchResponse body = restClient.get()
                .uri(properties.searchUri() + "?query={query}&display={display}&sort=sim",
                        query, properties.display())
                .header("X-Naver-Client-Id", properties.clientId())
                .header("X-Naver-Client-Secret", properties.clientSecret())
                .retrieve()
                .body(SearchResponse.class);
        return body == null || body.items() == null ? List.of() : body.items();
    }

    record SearchResponse(List<NaverShoppingItem> items) {
    }

    private static SimpleClientHttpRequestFactory requestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }
}
