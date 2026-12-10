package com.whattocook.user.demo;

import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.user.dto.TokenResponse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@Profile("demo")
@RequiredArgsConstructor
class DemoLoginService {

    private static final int ACCOUNT_COUNT = 10;

    private final JdbcClient jdbc;
    private final DemoLoginRequestGuard requestGuard;
    private final ObjectProvider<DemoLoginSessionAllocator> sessionAllocators;
    private final DemoSessionMetrics metrics;

    TokenResponse login(UUID requestId) {
        try {
            DemoLoginSessionAllocator allocator = sessionAllocators.getIfAvailable();
            if (allocator == null) {
                throw new BusinessException(ErrorCode.DEMO_LOGIN_UNAVAILABLE);
            }
            requestGuard.check(requestId);
            List<Long> candidates = new ArrayList<>(jdbc.sql("SELECT user_id FROM demo_account ORDER BY slot")
                    .query(Long.class)
                    .list());
            if (candidates.size() != ACCOUNT_COUNT) {
                throw new BusinessException(ErrorCode.DEMO_LOGIN_UNAVAILABLE);
            }
            Collections.shuffle(candidates);
            return allocator.allocate(requestId, candidates)
                    .orElseThrow(() -> new BusinessException(allocator.hasPendingReset() ? ErrorCode.DEMO_ACCOUNTS_RESETTING
                            : ErrorCode.DEMO_ACCOUNTS_IN_USE));
        } catch (BusinessException e) {
            metrics.allocationFailed(e.getErrorCode());
            throw e;
        } catch (DataAccessException e) {
            metrics.allocationFailed(ErrorCode.DEMO_LOGIN_UNAVAILABLE);
            // A failed read or guard must not proceed to token issuance.
            throw new BusinessException(ErrorCode.DEMO_LOGIN_UNAVAILABLE);
        }
    }
}
