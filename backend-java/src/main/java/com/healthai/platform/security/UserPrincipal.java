package com.healthai.platform.security;

import com.healthai.platform.domain.entity.User;
import com.healthai.platform.domain.enums.Role;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Authenticated principal stored in the security context. Built either from the database (login)
 * or from verified JWT claims (every other request, no DB hit). Authority is {@code ROLE_<role>}.
 */
public record UserPrincipal(UUID id, String email, Role role, String passwordHash, boolean enabled) implements UserDetails {

    public static UserPrincipal from(User user) {
        return new UserPrincipal(user.getId(), user.getEmail(), user.getRole(), user.getPasswordHash(), user.isEnabled());
    }

    public static UserPrincipal fromClaims(UUID id, String email, Role role) {
        return new UserPrincipal(id, email, role, null, true);
    }

    public boolean isAdmin() {
        return role == Role.ADMIN;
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

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public String toString() {
        return "UserPrincipal[id=" + id + ", email=" + email + ", role=" + role + "]";
    }
}
