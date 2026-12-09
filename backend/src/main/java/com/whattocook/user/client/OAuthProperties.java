package com.whattocook.user.client;

import com.whattocook.user.domain.SocialProvider;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/** 소셜 로그인 제공자별 설정. 비밀값(client-secret)은 환경변수로만 넣는다. */
@ConfigurationProperties(prefix = "app.oauth")
public record OAuthProperties(Provider kakao, Provider google) {

    /**
     * @param clientId     제공자 콘솔에서 발급한 클라이언트 ID (카카오는 REST API 키)
     * @param clientSecret 클라이언트 시크릿. 카카오는 콘솔에서 사용 설정했을 때만 넣는다.
     * @param redirectUri  프론트엔드 콜백 주소. 인가 코드를 받을 때 쓴 값과 같아야 한다.
     * @param tokenUri     인가 코드를 Access 토큰으로 바꾸는 주소
     * @param userInfoUri  사용자 정보 조회 주소
     */
    public record Provider(String clientId, String clientSecret, String redirectUri, String tokenUri,
                           String userInfoUri) {

        boolean isConfigured() {
            return StringUtils.hasText(clientId) && StringUtils.hasText(redirectUri)
                    && StringUtils.hasText(tokenUri) && StringUtils.hasText(userInfoUri);
        }
    }

    /** 설정이 없거나 비어 있으면 null. */
    Provider get(SocialProvider provider) {
        Provider p = switch (provider) {
            case KAKAO -> kakao;
            case GOOGLE -> google;
        };
        return p != null && p.isConfigured() ? p : null;
    }
}
