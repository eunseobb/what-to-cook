package com.whattocook.user.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.user.domain.SocialProvider;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class SocialOAuthClientTest {

    private static final OAuthProperties PROPERTIES = new OAuthProperties(
            new OAuthProperties.Provider("kakao-id", "", "http://localhost:5173/oauth/kakao",
                    "https://kauth.test/oauth/token", "https://kapi.test/v2/user/me"),
            new OAuthProperties.Provider("google-id", "google-secret", "http://localhost:5173/oauth/google",
                    "https://google.test/token", "https://google.test/userinfo"));

    private MockRestServiceServer server;
    private SocialOAuthClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new SocialOAuthClient(builder.build(), PROPERTIES);
    }

    @Test
    @DisplayName("구글: 인가 코드를 토큰으로 바꾸고 sub·email·email_verified·name을 읽는다")
    void google() {
        server.expect(requestTo("https://google.test/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().formDataContains(Map.of(
                        "grant_type", "authorization_code", "client_id", "google-id",
                        "client_secret", "google-secret", "redirect_uri", "http://localhost:5173/oauth/google",
                        "code", "auth-code")))
                .andRespond(withSuccess("{\"access_token\":\"g-token\",\"token_type\":\"Bearer\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://google.test/userinfo"))
                .andExpect(header("Authorization", "Bearer g-token"))
                .andRespond(withSuccess("""
                        {"sub":"1029","email":"chef@gmail.com","email_verified":true,"name":"요리사"}""",
                        MediaType.APPLICATION_JSON));

        SocialProfile profile = client.fetchProfile(SocialProvider.GOOGLE, "auth-code");

        assertThat(profile).isEqualTo(new SocialProfile("1029", "chef@gmail.com", true, "요리사"));
        server.verify();
    }

    @Test
    @DisplayName("카카오: 회원번호와 kakao_account의 이메일·인증 여부·닉네임을 읽고, 시크릿이 비면 보내지 않는다")
    void kakao() {
        server.expect(requestTo("https://kauth.test/oauth/token"))
                .andExpect(content().string(not(
                        containsString("client_secret"))))
                .andRespond(withSuccess("{\"access_token\":\"k-token\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://kapi.test/v2/user/me"))
                .andExpect(header("Authorization", "Bearer k-token"))
                .andRespond(withSuccess("""
                        {"id":123456789,"kakao_account":{"profile":{"nickname":"카카오닉"},
                         "email":"chef@kakao.com","is_email_valid":true,"is_email_verified":true}}""",
                        MediaType.APPLICATION_JSON));

        SocialProfile profile = client.fetchProfile(SocialProvider.KAKAO, "auth-code");

        assertThat(profile).isEqualTo(new SocialProfile("123456789", "chef@kakao.com", true, "카카오닉"));
    }

    @Test
    @DisplayName("카카오: 이메일 동의가 없거나 유효하지 않으면 email은 null, 인증은 false다")
    void kakaoWithoutEmail() {
        assertThat(SocialOAuthClient.parseKakao(readJson("{\"id\":1,\"kakao_account\":{}}")))
                .isEqualTo(new SocialProfile("1", null, false, null));
        assertThat(SocialOAuthClient.parseKakao(readJson("""
                {"id":1,"kakao_account":{"email":"a@b.c","is_email_valid":false,"is_email_verified":true}}""")))
                .extracting(SocialProfile::emailVerified).isEqualTo(false);
    }

    @Test
    @DisplayName("제공자가 인가 코드를 거절하면 SOCIAL_LOGIN_FAILED 예외가 난다")
    void providerRejects() {
        server.expect(requestTo("https://google.test/token"))
                .andRespond(withBadRequest().body("{\"error\":\"invalid_grant\"}")
                        .contentType(MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchProfile(SocialProvider.GOOGLE, "used-code"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.SOCIAL_LOGIN_FAILED);
    }

    @Test
    @DisplayName("설정이 비어 있는 제공자는 호출하지 않고 UNSUPPORTED_SOCIAL_PROVIDER 예외가 난다")
    void unconfiguredProvider() {
        SocialOAuthClient unconfigured = new SocialOAuthClient(RestClient.create(), new OAuthProperties(
                new OAuthProperties.Provider("", "", "", "https://kauth.test", "https://kapi.test"), null));

        assertThatThrownBy(() -> unconfigured.fetchProfile(SocialProvider.KAKAO, "code"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.UNSUPPORTED_SOCIAL_PROVIDER);
        assertThatThrownBy(() -> unconfigured.fetchProfile(SocialProvider.GOOGLE, "code"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.UNSUPPORTED_SOCIAL_PROVIDER);
    }

    private static JsonNode readJson(String json) {
        try {
            return new ObjectMapper().readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
