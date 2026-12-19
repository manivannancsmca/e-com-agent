package com.ecom.user.account;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.common.security.CurrentUser;
import com.ecom.common.web.PageResponse;
import com.ecom.user.account.UserDtos.UpdateProfileRequest;
import com.ecom.user.account.UserDtos.UpdateRolesRequest;
import com.ecom.user.account.UserDtos.UpdateStatusRequest;
import com.ecom.user.account.UserDtos.UserResponse;

/** Profile endpoints for the signed-in user, plus user administration for ADMIN (read access for SUPERVISOR). */
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final AccountService accountService;

    public UserController(AccountService accountService) {
        this.accountService = accountService;
    }

    @GetMapping("/me")
    public UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        return accountService.getUser(CurrentUser.from(jwt).userId());
    }

    @PutMapping("/me")
    public UserResponse updateMe(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UpdateProfileRequest request) {
        return accountService.updateProfile(CurrentUser.from(jwt).userId(), request.fullName());
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public PageResponse<UserResponse> list(@PageableDefault(size = 20, sort = "id") Pageable pageable) {
        return accountService.listUsers(pageable);
    }

    @GetMapping("/{userId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    public UserResponse get(@PathVariable long userId) {
        return accountService.getUser(userId);
    }

    @PutMapping("/{userId}/roles")
    @PreAuthorize("hasRole('ADMIN')")
    public UserResponse replaceRoles(@AuthenticationPrincipal Jwt jwt, @PathVariable long userId,
            @Valid @RequestBody UpdateRolesRequest request) {
        return accountService.replaceRoles(CurrentUser.from(jwt).userId(), userId, request.roles());
    }

    @PatchMapping("/{userId}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public UserResponse setStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable long userId,
            @Valid @RequestBody UpdateStatusRequest request) {
        return accountService.setEnabled(CurrentUser.from(jwt).userId(), userId, request.enabled());
    }
}
