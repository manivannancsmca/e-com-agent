package com.ecom.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import com.ecom.common.exception.ApiException;

class CurrentUserTest {

    @Test
    void customerTokenGivesNumericUserId() {
        CurrentUser user = CurrentUser.from(jwt("101", List.of(Roles.CUSTOMER)));

        assertThat(user.userId()).isEqualTo(101L);
        assertThat(user.isStaffOrService()).isFalse();
    }

    @Test
    void serviceTokenIsNotAUser() {
        CurrentUser service = CurrentUser.from(jwt("service:order-service", List.of(Roles.SERVICE)));

        assertThat(service.isService()).isTrue();
        assertThat(service.isStaffOrService()).isTrue();
        assertThatThrownBy(service::userId).isInstanceOf(ApiException.class);
    }

    @Test
    void serviceSubjectWithoutServiceRoleIsNotTrusted() {
        // A user id that merely looks like a service name must not gain service privileges.
        CurrentUser fake = CurrentUser.from(jwt("service:order-service", List.of(Roles.CUSTOMER)));

        assertThat(fake.isService()).isFalse();
        assertThat(fake.isStaffOrService()).isFalse();
    }

    private static Jwt jwt(String subject, List<String> roles) {
        return Jwt.withTokenValue("token").header("alg", "RS256").subject(subject).claim(Roles.CLAIM, roles)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
    }
}
