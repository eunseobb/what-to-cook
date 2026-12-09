package com.whattocook.user.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.user.domain.SocialProvider;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * 인가 코드를 제공자 Access 토큰으로 바꾸고 사용자 정보를 조회한다.
 * 토큰 교환은 두 제공자가 같고, 사용자 정보 응답 형식만 다르다.
 */
@Slf4j
@Component
public class SocialOAuthClient {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    private final RestClient restClient;
    private final OAuthProperties properties;

    @Autowired
    public SocialOAuthClient(RestClient.Builder builder, OAuthProperties properties) {
        this(builder.clone().requestFactory(requestFactory()).build(), properties);
    }

    SocialOAuthClient(RestClient restClient, OAuthProperties properties) {
        this.restClient = restClient;
        this.properties = properties;
    }

    public SocialProfile fetchProfile(SocialProvider provider, String code) {
        OAuthProperties.Provider config = properties.get(provider);
        if (config == null) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_SOCIAL_PROVIDER);
        }
        try {
            String accessToken = exchangeCode(config, code);
            JsonNode body = restClient.get()
                    .uri(config.userInfoUri())
                    .headers(h -> h.setBearerAuth(accessToken))
                    .retrieve()
                    .body(JsonNode.class);
            SocialProfile profile = switch (provider) {
                case GOOGLE -> parseGoogle(body);
                case KAKAO -> parseKakao(body);
            };
            if (!StringUtils.hasText(profile.providerUserId())) {
                throw new BusinessException(ErrorCode.SOCIAL_LOGIN_FAILED);
            }
            return profile;
        } catch (RestClientException e) {
            // 인가 코드 만료·재사용(4xx)과 제공자 장애(5xx·타임아웃)를 같은 에러로 돌려준다. 코드 값은 로그에 남기지 않는다.
            log.warn("소셜 로그인 제공자 호출 실패: provider={}, error={}", provider, e.getMessage());
            throw new BusinessException(ErrorCode.SOCIAL_LOGIN_FAILED);
        }
    }

    private String exchangeCode(OAuthProperties.Provider config, String code) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", config.clientId());
        if (StringUtils.hasText(config.clientSecret())) {
            form.add("client_secret", config.clientSecret());
        }
        form.add("redirect_uri", config.redirectUri());
        form.add("code", code);
        JsonNode body = restClient.post()
                .uri(config.tokenUri())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(JsonNode.class);
        String accessToken = text(body, "access_token");
        if (accessToken == null) {
            throw new BusinessException(ErrorCode.SOCIAL_LOGIN_FAILED);
        }
        return accessToken;
    }

    // https://developers.google.com/identity/openid-connect/openid-connect#obtainuserinfo
    static SocialProfile parseGoogle(JsonNode body) {
        return new SocialProfile(text(body, "sub"), text(body, "email"),
                body != null && body.path("email_verified").asBoolean(false), text(body, "name"));
    }

    // https://developers.kakao.com/docs/latest/ko/kakaologin/rest-api#req-user-info
    static SocialProfile parseKakao(JsonNode body) {
        JsonNode account = body == null ? null : body.path("kakao_account");
        boolean verified = account != null
                && account.path("is_email_valid").asBoolean(false)
                && account.path("is_email_verified").asBoolean(false);
        String id = body != null && body.path("id").isIntegralNumber() ? body.path("id").asText() : null;
        return new SocialProfile(id, text(account, "email"), verified,
                account == null ? null : text(account.path("profile"), "nickname"));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.path(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private static SimpleClientHttpRequestFactory requestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }
}
