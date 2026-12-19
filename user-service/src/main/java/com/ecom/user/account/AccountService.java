package com.ecom.user.account;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.common.exception.BusinessRuleException;
import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.NotFoundException;
import com.ecom.common.security.Roles;
import com.ecom.common.web.PageResponse;
import com.ecom.user.account.UserDtos.UserResponse;

/**
 * User accounts: creation, profile changes and role administration.
 * Every method maps to DTOs inside the transaction, so lazy-loaded roles are always available.
 */
@Service
@Transactional(readOnly = true)
public class AccountService {

    private final UserRepository users;
    private final RoleRepository roles;
    private final PasswordEncoder passwordEncoder;

    public AccountService(UserRepository users, RoleRepository roles, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.roles = roles;
        this.passwordEncoder = passwordEncoder;
    }

    /** Self-registration always creates a CUSTOMER. Staff roles can only be granted by an administrator. */
    @Transactional
    public UserResponse registerCustomer(String email, String rawPassword, String fullName) {
        String normalisedEmail = normaliseEmail(email);
        if (users.existsByEmail(normalisedEmail)) {
            throw new ConflictException("EMAIL_ALREADY_REGISTERED", "An account with this email already exists.");
        }
        Role customer = roles.findByName(Roles.CUSTOMER)
                .orElseThrow(() -> new IllegalStateException("Role CUSTOMER is missing from the database"));
        User user = new User(normalisedEmail, passwordEncoder.encode(rawPassword), fullName.trim(), Set.of(customer));
        return UserResponse.from(users.save(user));
    }

    public UserResponse getUser(long userId) {
        return UserResponse.from(findUser(userId));
    }

    public PageResponse<UserResponse> listUsers(Pageable pageable) {
        return PageResponse.from(users.findAll(pageable), UserResponse::from);
    }

    @Transactional
    public UserResponse updateProfile(long userId, String fullName) {
        User user = findUser(userId);
        user.changeFullName(fullName.trim());
        return UserResponse.from(user);
    }

    @Transactional
    public UserResponse replaceRoles(long actingAdminId, long userId, Set<String> requestedRoles) {
        Set<String> roleNames = requestedRoles.stream()
                .map(name -> name.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toSet());
        Set<Role> newRoles = new HashSet<>(roles.findByNameIn(roleNames));
        if (newRoles.size() != roleNames.size()) {
            throw new BusinessRuleException("UNKNOWN_ROLE",
                    "Unknown role in " + roleNames + ". Allowed: CUSTOMER, ADMIN, SUPERVISOR.");
        }
        if (actingAdminId == userId && !roleNames.contains(Roles.ADMIN)) {
            // Prevents an administrator from locking everyone out by mistake.
            throw new BusinessRuleException("CANNOT_REMOVE_OWN_ADMIN_ROLE",
                    "Administrators cannot remove their own ADMIN role.");
        }
        User user = findUser(userId);
        user.replaceRoles(newRoles);
        return UserResponse.from(user);
    }

    @Transactional
    public UserResponse setEnabled(long actingAdminId, long userId, boolean enabled) {
        if (actingAdminId == userId && !enabled) {
            throw new BusinessRuleException("CANNOT_DISABLE_SELF", "Administrators cannot disable their own account.");
        }
        User user = findUser(userId);
        user.setEnabled(enabled);
        return UserResponse.from(user);
    }

    static String normaliseEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private User findUser(long userId) {
        return users.findById(userId)
                .orElseThrow(() -> new NotFoundException("USER_NOT_FOUND", "User " + userId + " not found."));
    }
}
