package com.fooddelivery.menu.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public class JwtRoleConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    private final String rolesClaim;

    public JwtRoleConverter(String rolesClaim) {
        this.rolesClaim = rolesClaim;
    }

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        Object rawRoles = jwt.getClaim(rolesClaim);
        Set<String> normalizedRoles = extractRoles(rawRoles);
        return normalizedRoles.stream()
                .map(SimpleGrantedAuthority::new)
                .collect(Collectors.toUnmodifiableList());
    }

    private Set<String> extractRoles(Object rawRoles) {
        Set<String> roles = new LinkedHashSet<>();
        if (rawRoles instanceof Collection<?> collection) {
            for (Object entry : collection) {
                addRole(roles, entry);
            }
        } else if (rawRoles instanceof String str && !str.isBlank()) {
            Arrays.stream(str.split("[,\\s]+"))
                    .forEach(token -> addRole(roles, token));
        }
        return roles;
    }

    private void addRole(Set<String> target, Object entry) {
        if (entry == null) {
            return;
        }
        String role = entry.toString().trim().toUpperCase(Locale.ROOT);
        if (role.isEmpty()) {
            return;
        }
        if (!role.startsWith("ROLE_")) {
            role = "ROLE_" + role;
        }
        target.add(role);
    }
}
