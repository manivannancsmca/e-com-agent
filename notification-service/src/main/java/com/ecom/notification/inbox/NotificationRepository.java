package com.ecom.notification.inbox;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

/** Newest first everywhere; the id breaks ties between notifications created in the same instant. */
public interface NotificationRepository extends JpaRepository<Notification, Long> {

    // A customer's inbox
    List<Notification> findByRecipientCustomerIdOrderByCreatedAtDescIdDesc(Long customerId, Limit limit);

    List<Notification> findByRecipientCustomerIdAndReadAtIsNullOrderByCreatedAtDescIdDesc(Long customerId,
            Limit limit);

    long countByRecipientCustomerIdAndReadAtIsNull(Long customerId);

    Optional<Notification> findByIdAndRecipientCustomerId(Long id, Long customerId);

    // A staff inbox (shared by everyone with the role)
    List<Notification> findByRecipientRoleOrderByCreatedAtDescIdDesc(String role, Limit limit);

    List<Notification> findByRecipientRoleAndReadAtIsNullOrderByCreatedAtDescIdDesc(String role, Limit limit);

    long countByRecipientRoleAndReadAtIsNull(String role);

    Optional<Notification> findByIdAndRecipientRole(Long id, String role);

    // Tests and checks
    List<Notification> findBySourceEventId(String sourceEventId);
}
