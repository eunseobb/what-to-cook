package com.whattocook.user.demo;

import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.user.dto.TokenResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("demo")
@RequestMapping("/api/auth/demo")
@RequiredArgsConstructor
public class DemoLoginController {

    private final DemoLoginService loginService;

    @PostMapping("/login")
    public ResponseEntity<TokenResponse> login(@RequestHeader(name = "Idempotency-Key", required = false) String key) {
        UUID requestId;
        try {
            requestId = UUID.fromString(key == null ? "" : key);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (!requestId.toString().equalsIgnoreCase(key)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(loginService.login(requestId));
    }
}
