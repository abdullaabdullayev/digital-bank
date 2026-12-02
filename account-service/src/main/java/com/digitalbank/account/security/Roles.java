package com.digitalbank.account.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

/** Realm roles defined in Keycloak (see infra/keycloak/digital-bank-realm.json). */
public final class Roles {

    public static final String CUSTOMER = "CUSTOMER";
    public static final String TELLER = "TELLER";
    public static final String ADMIN = "ADMIN";

    private Roles() {
    }

    /** Bank employees act on behalf of any customer. */
    public static boolean isStaff(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(a -> a.equals("ROLE_" + TELLER) || a.equals("ROLE_" + ADMIN));
    }
}
