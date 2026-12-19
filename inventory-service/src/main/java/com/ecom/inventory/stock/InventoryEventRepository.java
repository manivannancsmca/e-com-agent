package com.ecom.inventory.stock;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface InventoryEventRepository extends JpaRepository<InventoryEvent, Long> {

    List<InventoryEvent> findByOrderRefOrderByIdAsc(String orderRef);
}
