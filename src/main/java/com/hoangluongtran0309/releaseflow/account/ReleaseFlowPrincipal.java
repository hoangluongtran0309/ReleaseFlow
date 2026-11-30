package com.hoangluongtran0309.releaseflow.account;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.io.Serial;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public final class ReleaseFlowPrincipal implements UserDetails {

    @Serial
    private static final long serialVersionUID = 1L;

    private final UUID userId;
    private final UUID organizationId;
    private final String displayName;
    private final String email;
    private final String passwordHash;
    private final AppUserRole role;
    // The account's session version at sign-in; a session whose version is no longer the
    // account's is refused (ADR-0043).
    private final int sessionVersion;

    ReleaseFlowPrincipal(AppUser user) {
        this.userId = user.getId();
        this.organizationId = user.getOrganizationId();
        this.displayName = user.getDisplayName();
        this.email = user.getEmail();
        this.passwordHash = user.passwordHash();
        this.role = user.getRole();
        this.sessionVersion = user.getSessionVersion();
    }

    int sessionVersion() {
        return sessionVersion;
    }

    public UUID userId() {
        return userId;
    }

    public UUID organizationId() {
        return organizationId;
    }

    public String displayName() {
        return displayName;
    }

    public AppUserRole role() {
        return role;
    }

    /**
     * Refuses anyone but an administrator, as the URL rule does, so an administrator-only write
     * holds wherever it is called from (#159). The refusal travels to the security filter's
     * access-denied handler, so a member gets exactly what the URL rule gives: 403
     * {@code access_denied} from the API, the forbidden page in a browser.
     */
    public void requireAdministrator() {
        if (role != AppUserRole.ADMIN) {
            throw new AccessDeniedException("Administrator role required.");
        }
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return email;
    }
}
