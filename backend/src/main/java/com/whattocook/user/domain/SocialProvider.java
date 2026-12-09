package com.whattocook.user.domain;

import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import java.util.Locale;

/** 소셜 로그인 제공자. */
public enum SocialProvider {
    KAKAO, GOOGLE;

    /** API 경로의 제공자 이름(kakao, google)을 enum으로 바꾼다. 모르는 이름이면 UNSUPPORTED_SOCIAL_PROVIDER. */
    public static SocialProvider from(String name) {
        try {
            return valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_SOCIAL_PROVIDER);
        }
    }
}
