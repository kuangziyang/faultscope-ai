package com.example.order;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {
    private final InventoryClient inventoryClient;
    private final OrderItemRepository orderItemRepository;

    public OrderService(InventoryClient inventoryClient, OrderItemRepository orderItemRepository) {
        this.inventoryClient = inventoryClient;
        this.orderItemRepository = orderItemRepository;
    }

    @Transactional(timeout = 30)
    public void submitOrder(long orderId) {
        inventoryClient.reserve(orderId);
        orderItemRepository.batchUpdatePaid(orderId);
    }
}

interface InventoryClient {
    void reserve(long orderId);
}

interface OrderItemRepository {
    void batchUpdatePaid(long orderId);
}
