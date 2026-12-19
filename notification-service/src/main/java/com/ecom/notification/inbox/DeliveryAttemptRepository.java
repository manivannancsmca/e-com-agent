package com.ecom.notification.inbox;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DeliveryAttemptRepository extends JpaRepository<DeliveryAttempt, Long> {

    List<DeliveryAttempt> findByNotificationIdOrderById(Long notificationId);
}
