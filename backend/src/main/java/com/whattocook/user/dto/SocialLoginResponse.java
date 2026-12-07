package com.whattocook.user.dto;

/**
 * 소셜 로그인 응답. 토큰은 이메일 로그인({@link TokenResponse})과 같은 방식으로 쓴다.
 *
 * @param newUser 이번 요청으로 처음 가입했으면 true. 클라이언트는 온보딩 화면으로 보낸다.
 */
public record SocialLoginResponse(String accessToken, String refreshToken, boolean newUser) {
}
