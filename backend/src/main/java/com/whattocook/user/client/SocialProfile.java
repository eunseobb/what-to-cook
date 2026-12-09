package com.whattocook.user.client;

/**
 * 소셜 제공자에서 받은 사용자 정보.
 *
 * @param providerUserId 제공자 안에서 유일한 사용자 식별자
 * @param email          이메일. 제공에 동의하지 않았으면 null
 * @param emailVerified  제공자가 인증을 마친 이메일인지
 * @param name           표시 이름. 없으면 null
 */
public record SocialProfile(String providerUserId, String email, boolean emailVerified, String name) {
}
