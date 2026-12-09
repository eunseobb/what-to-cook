package com.whattocook.user.dto;

import jakarta.validation.constraints.NotBlank;

/** @param code 제공자 로그인 후 프론트엔드 콜백 주소로 받은 인가 코드 */
public record SocialLoginRequest(@NotBlank String code) {
}
