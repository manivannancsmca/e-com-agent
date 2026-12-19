package com.ecom.notification.inbox;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.common.security.CurrentUser;
import com.ecom.notification.inbox.NotificationDtos.NotificationPage;
import com.ecom.notification.inbox.NotificationDtos.NotificationResponse;

/**
 * The caller's inbox. Customers get their own notifications; supervisors and administrators get the shared
 * SUPERVISOR inbox (refund approvals, escalations). Other services have no inbox.
 */
@RestController
@RequestMapping("/api/v1/notifications")
@PreAuthorize("hasAnyRole('CUSTOMER', 'SUPERVISOR', 'ADMIN')")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    /** Newest first, at most {@code notification.page-size}. */
    @GetMapping
    public NotificationPage list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "false") boolean unreadOnly) {
        return notificationService.list(CurrentUser.from(jwt), unreadOnly);
    }

    @PostMapping("/{id}/read")
    public NotificationResponse markRead(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        return notificationService.markRead(CurrentUser.from(jwt), id);
    }
}
