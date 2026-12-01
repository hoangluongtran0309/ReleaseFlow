package com.hoangluongtran0309.releaseflow.support;

import com.hoangluongtran0309.releaseflow.account.ReleaseFlowPrincipal;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

/** The signed-in person a session holds, as a controller receives them. */
public final class SessionPrincipal {

    private SessionPrincipal() {
    }

    public static ReleaseFlowPrincipal of(MockHttpSession session) {
        SecurityContext context = (SecurityContext) session.getAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        return (ReleaseFlowPrincipal) context.getAuthentication().getPrincipal();
    }
}
