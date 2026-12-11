package com.whattocook.global.security;

import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;

public final class DemoSessionIdentity {

    private DemoSessionIdentity() {
    }

    /** Returns the validated demo session associated with the current request, if any. */
    public static UUID current() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getDetails() instanceof UUID sessionId ? sessionId : null;
    }
}
