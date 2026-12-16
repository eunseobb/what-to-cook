package com.whattocook.global.error;

import java.time.Duration;
import lombok.Getter;

/** 잠시 뒤 다시 시도하면 되는 거절(429 등). 응답에 Retry-After(초)를 넣어 클라이언트가 바로 재시도하지 않게 한다. */
@Getter
public class RetryAfterException extends BusinessException {

    private final Duration retryAfter;

    public RetryAfterException(ErrorCode errorCode, Duration retryAfter) {
        super(errorCode);
        this.retryAfter = retryAfter;
    }

    /** Retry-After는 정수 초다. 1초 미만은 올려 0초(즉시 재시도)를 주지 않는다. */
    public long retryAfterSeconds() {
        return Math.max(1, (retryAfter.toMillis() + 999) / 1000);
    }
}
