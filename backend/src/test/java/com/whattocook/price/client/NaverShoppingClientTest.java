package com.whattocook.price.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

class NaverShoppingClientTest {

    private static final NaverShoppingProperties PROPERTIES = new NaverShoppingProperties("client-id",
            "client-secret", "https://naver.test/v1/search/shop.json", 20, 500, Duration.ZERO, 3,
            new BigDecimal("0.5"));

    private MockRestServiceServer server;
    private NaverShoppingClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new NaverShoppingClient(builder.build(), PROPERTIES);
    }

    @Test
    @DisplayName("인증 헤더와 검색어·상위 N개로 호출하고 상품 목록을 읽는다")
    void search() {
        server.expect(requestTo(startsWith("https://naver.test/v1/search/shop.json")))
                .andExpect(queryParam("query", "%EB%8C%80%ED%8C%8C"))
                .andExpect(queryParam("display", "20"))
                .andExpect(header("X-Naver-Client-Id", "client-id"))
                .andExpect(header("X-Naver-Client-Secret", "client-secret"))
                .andRespond(withSuccess("""
                        {"total":1,"items":[{"title":"<b>대파</b> 1kg","link":"https://x","lprice":"2990","hprice":"",
                        "mallName":"몰","category1":"식품","category2":"농산물","category3":"채소","category4":"파",
                        "productType":"1"}]}""", MediaType.APPLICATION_JSON));

        assertThat(client.search("대파")).containsExactly(
                new NaverShoppingItem("<b>대파</b> 1kg", "2990", "식품", "농산물", "채소", "파", "1"));
        server.verify();
    }

    @Test
    @DisplayName("API 오류는 RestClientException으로 던진다")
    void error() {
        server.expect(requestTo(startsWith("https://naver.test"))).andRespond(withServerError());

        assertThatThrownBy(() -> client.search("대파")).isInstanceOf(RestClientException.class);
    }
}
