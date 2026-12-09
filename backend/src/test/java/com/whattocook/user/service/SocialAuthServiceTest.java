package com.whattocook.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.user.client.SocialOAuthClient;
import com.whattocook.user.client.SocialProfile;
import com.whattocook.user.domain.SocialProvider;
import com.whattocook.user.domain.User;
import com.whattocook.user.domain.UserSocialAccount;
import com.whattocook.user.dto.SocialLoginResponse;
import com.whattocook.user.dto.TokenResponse;
import com.whattocook.user.repository.UserPreferenceTagRepository;
import com.whattocook.user.repository.UserRepository;
import com.whattocook.user.repository.UserSocialAccountRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SocialAuthServiceTest {

    @Mock
    private SocialOAuthClient oauthClient;
    @Mock
    private UserRepository userRepository;
    @Mock
    private UserSocialAccountRepository socialAccountRepository;
    @Mock
    private UserPreferenceTagRepository preferenceTagRepository;
    @Mock
    private AuthService authService;
    @Mock
    private TransactionTemplate transactionTemplate;

    private SocialAuthService socialAuthService;

    @BeforeEach
    void setUp() {
        socialAuthService = new SocialAuthService(oauthClient, userRepository, socialAccountRepository,
                preferenceTagRepository, authService, transactionTemplate);
        given(transactionTemplate.execute(any()))
                .willAnswer(inv -> inv.<TransactionCallback<?>>getArgument(0).doInTransaction(null));
        given(authService.issueTokens(any())).willReturn(new TokenResponse("access", "refresh"));
    }

    @Test
    @DisplayName("이미 연결된 소셜 계정이면 그 사용자로 로그인하고, 온보딩을 마쳤으면 newUser=false다")
    void linkedAccount() {
        User user = withId(new User("chef@example.com", "hashed", "요리사"), 1L);
        given(preferenceTagRepository.existsByUserId(1L)).willReturn(true);
        given(oauthClient.fetchProfile(SocialProvider.GOOGLE, "code"))
                .willReturn(new SocialProfile("sub-1", null, false, "요리사"));
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.GOOGLE, "sub-1"))
                .willReturn(Optional.of(new UserSocialAccount(user, SocialProvider.GOOGLE, "sub-1")));

        SocialLoginResponse response = socialAuthService.login("google", "code");

        assertThat(response).isEqualTo(new SocialLoginResponse("access", "refresh", false));
        verify(authService).issueTokens(1L);
        verify(socialAccountRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("연결된 계정이라도 온보딩 전(선호 태그 없음)이면 newUser=true로 온보딩에 보낸다")
    void linkedAccountBeforeOnboarding() {
        User user = withId(User.social("chef@example.com", "요리사"), 1L);
        given(oauthClient.fetchProfile(SocialProvider.GOOGLE, "code"))
                .willReturn(new SocialProfile("sub-1", null, false, "요리사"));
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.GOOGLE, "sub-1"))
                .willReturn(Optional.of(new UserSocialAccount(user, SocialProvider.GOOGLE, "sub-1")));
        given(preferenceTagRepository.existsByUserId(1L)).willReturn(false);

        assertThat(socialAuthService.login("google", "code").newUser()).isTrue();
        verify(socialAccountRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("인증된 이메일이 같은 기존 사용자가 있으면 그 계정에 소셜 계정을 연결한다")
    void autoLinkByVerifiedEmail() {
        User user = withId(new User("chef@example.com", "hashed", "요리사"), 1L);
        given(oauthClient.fetchProfile(SocialProvider.KAKAO, "code"))
                .willReturn(new SocialProfile("12345", "Chef@Example.com", true, "카카오닉"));
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.KAKAO, "12345"))
                .willReturn(Optional.empty());
        given(userRepository.findByEmail("chef@example.com")).willReturn(Optional.of(user));
        given(preferenceTagRepository.existsByUserId(1L)).willReturn(true);

        SocialLoginResponse response = socialAuthService.login("KAKAO", "code");

        ArgumentCaptor<UserSocialAccount> captor = ArgumentCaptor.forClass(UserSocialAccount.class);
        verify(socialAccountRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getUser()).isSameAs(user);
        assertThat(captor.getValue().getProviderUserId()).isEqualTo("12345");
        assertThat(response.newUser()).isFalse();
        verify(userRepository, never()).save(any());
        verify(authService).issueTokens(1L);
    }

    @Test
    @DisplayName("처음 로그인하면 비밀번호 없는 사용자를 만들고 newUser=true다")
    void createNewUser() {
        given(oauthClient.fetchProfile(SocialProvider.GOOGLE, "code"))
                .willReturn(new SocialProfile("sub-1", "new@example.com", true, "  " + "가".repeat(35) + "  "));
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.GOOGLE, "sub-1"))
                .willReturn(Optional.empty());
        given(userRepository.findByEmail("new@example.com")).willReturn(Optional.empty());
        given(userRepository.save(any(User.class))).willAnswer(inv -> withId(inv.getArgument(0), 7L));

        SocialLoginResponse response = socialAuthService.login("google", "code");

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        User created = captor.getValue();
        assertThat(created.getEmail()).isEqualTo("new@example.com");
        assertThat(created.getPassword()).isNull();
        assertThat(created.getNickname()).isEqualTo("가".repeat(30));
        assertThat(response.newUser()).isTrue();
        verify(authService).issueTokens(7L);
    }

    @Test
    @DisplayName("이름이 없으면 이메일 앞부분을 닉네임으로 쓴다")
    void nicknameFallback() {
        assertThat(SocialAuthService.nickname(new SocialProfile("1", "cook@example.com", true, " "), "cook@example.com"))
                .isEqualTo("cook");
    }

    @Test
    @DisplayName("이메일이 없으면 가입하지 않고 VERIFIED_EMAIL_REQUIRED 예외가 난다")
    void missingEmail() {
        given(oauthClient.fetchProfile(SocialProvider.KAKAO, "code"))
                .willReturn(new SocialProfile("12345", null, false, "닉"));
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.KAKAO, "12345"))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> socialAuthService.login("kakao", "code"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.VERIFIED_EMAIL_REQUIRED);
        verify(userRepository, never()).save(any());
        verify(socialAccountRepository, never()).saveAndFlush(any());
        verify(authService, never()).issueTokens(any());
    }

    @Test
    @DisplayName("인증되지 않은 이메일이면 기존 계정에 연결하지 않고 VERIFIED_EMAIL_REQUIRED 예외가 난다")
    void unverifiedEmail() {
        given(oauthClient.fetchProfile(SocialProvider.GOOGLE, "code"))
                .willReturn(new SocialProfile("sub-1", "chef@example.com", false, "요리사"));
        given(socialAccountRepository.findByProviderAndProviderUserId(SocialProvider.GOOGLE, "sub-1"))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> socialAuthService.login("google", "code"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.VERIFIED_EMAIL_REQUIRED);
        verify(userRepository, never()).findByEmail(any());
        verify(socialAccountRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("동시 첫 로그인으로 유니크 제약에 걸리면 SOCIAL_LOGIN_FAILED 예외로 바꾼다")
    void concurrentFirstLogin() {
        given(oauthClient.fetchProfile(SocialProvider.GOOGLE, "code"))
                .willReturn(new SocialProfile("sub-1", "new@example.com", true, "요리사"));
        willThrow(new DataIntegrityViolationException("uk")).given(transactionTemplate).execute(any());

        assertThatThrownBy(() -> socialAuthService.login("google", "code"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.SOCIAL_LOGIN_FAILED);
        verify(authService, never()).issueTokens(any());
    }

    @Test
    @DisplayName("지원하지 않는 제공자면 제공자를 호출하지 않고 UNSUPPORTED_SOCIAL_PROVIDER 예외가 난다")
    void unsupportedProvider() {
        assertThatThrownBy(() -> socialAuthService.login("naver", "code"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.UNSUPPORTED_SOCIAL_PROVIDER);
        verifyNoInteractions(oauthClient);
    }

    private static User withId(User user, Long id) {
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }
}
