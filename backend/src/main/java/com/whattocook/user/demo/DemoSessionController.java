package com.whattocook.user.demo;

import com.whattocook.global.security.DemoSessionIdentity;
import com.whattocook.user.dto.RefreshTokenRequest;
import com.whattocook.user.dto.TokenResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("demo")
@RequestMapping("/api/auth/demo")
@RequiredArgsConstructor
class DemoSessionController {

    private final DemoSessionService sessions;

    @PostMapping("/refresh")
    ResponseEntity<TokenResponse> refresh(@Valid @RequestBody RefreshTokenRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sessions.refresh(request.refreshToken()));
    }

    @PostMapping("/heartbeat")
    ResponseEntity<Void> heartbeat() {
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@AuthenticationPrincipal Long userId) {
        sessions.logout(userId, DemoSessionIdentity.current());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
