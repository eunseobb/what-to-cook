package com.whattocook.user.demo;

import com.whattocook.user.dto.TokenResponse;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DemoLoginSessionAllocator {

    /**
     * Try the candidates in the given order. Only issue tokens after the account is exclusively
     * leased and reset is confirmed. Concurrent requests with the same key must not allocate
     * another session. Return empty when all candidates are unavailable.
     */
    Optional<TokenResponse> allocate(UUID requestId, List<Long> randomizedUserIds);

    default boolean hasPendingReset() {
        return false;
    }
}
