package com.whattocook.user.service;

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
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

/**
 * 소셜 로그인. 이미 연결된 소셜 계정이면 그 사용자로 로그인하고,
 * 처음이면 제공자가 인증한 이메일로 기존 사용자에 연결하거나 새로 가입시킨다.
 * 인증되지 않았거나 없는 이메일로는 연결·가입하지 않는다(남의 이메일 계정 탈취 방지).
 */
@Service
@RequiredArgsConstructor
public class SocialAuthService {

    private static final int NICKNAME_MAX_LENGTH = 30;

    private final SocialOAuthClient oauthClient;
    private final UserRepository userRepository;
    private final UserSocialAccountRepository socialAccountRepository;
    private final UserPreferenceTagRepository preferenceTagRepository;
    private final AuthService authService;
    private final TransactionTemplate transactionTemplate;

    // 제공자 HTTP 호출은 DB 트랜잭션 밖에서 해서 응답을 기다리는 동안 커넥션을 잡지 않는다.
    public SocialLoginResponse login(String providerName, String code) {
        SocialProvider provider = SocialProvider.from(providerName);
        SocialProfile profile = oauthClient.fetchProfile(provider, code);
        Long userId;
        try {
            userId = transactionTemplate.execute(status -> findOrCreateUser(provider, profile));
        } catch (DataIntegrityViolationException e) {
            // shortcut: 같은 계정의 첫 로그인이 동시에 오면 유니크 제약에 걸려 한쪽은 실패로 돌려준다, 재시도로 충분하다.
            throw new BusinessException(ErrorCode.SOCIAL_LOGIN_FAILED);
        }
        // 계정 생성 여부가 아니라 온보딩(선호 태그 필수) 완료로 판단한다. 첫 토큰 발급이 실패해도 재로그인 때 온보딩으로 보낸다.
        boolean newUser = !preferenceTagRepository.existsByUserId(userId);
        TokenResponse tokens = authService.issueTokens(userId);
        return new SocialLoginResponse(tokens.accessToken(), tokens.refreshToken(), newUser);
    }

    private Long findOrCreateUser(SocialProvider provider, SocialProfile profile) {
        var linked = socialAccountRepository.findByProviderAndProviderUserId(provider, profile.providerUserId());
        if (linked.isPresent()) {
            return linked.get().getUser().getId();
        }
        if (!StringUtils.hasText(profile.email()) || !profile.emailVerified()) {
            throw new BusinessException(ErrorCode.VERIFIED_EMAIL_REQUIRED);
        }
        String email = AuthService.normalizeEmail(profile.email());
        User existing = userRepository.findByEmail(email).orElse(null);
        User user = existing != null ? existing : userRepository.save(User.social(email, nickname(profile, email)));
        socialAccountRepository.saveAndFlush(new UserSocialAccount(user, provider, profile.providerUserId()));
        return user.getId();
    }

    static String nickname(SocialProfile profile, String email) {
        String name = StringUtils.hasText(profile.name()) ? profile.name().trim() : email.split("@", 2)[0];
        return name.length() > NICKNAME_MAX_LENGTH ? name.substring(0, NICKNAME_MAX_LENGTH) : name;
    }
}
