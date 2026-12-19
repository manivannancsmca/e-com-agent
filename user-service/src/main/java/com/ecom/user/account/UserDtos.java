package com.ecom.user.account;

import java.time.Instant;
import java.util.Set;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the user endpoints. Entities are never exposed directly. */
public final class UserDtos {

    private UserDtos() {
    }

    public record UserResponse(Long id, String email, String fullName, Set<String> roles, boolean enabled,
            Instant createdAt) {

        public static UserResponse from(User user) {
            return new UserResponse(user.getId(), user.getEmail(), user.getFullName(), user.roleNames(),
                    user.isEnabled(), user.getCreatedAt());
        }
    }

    public record UpdateProfileRequest(@NotBlank @Size(max = 120) String fullName) {
    }

    public record UpdateRolesRequest(@NotEmpty Set<@NotBlank String> roles) {
    }

    public record UpdateStatusRequest(@NotNull Boolean enabled) {
    }
}
