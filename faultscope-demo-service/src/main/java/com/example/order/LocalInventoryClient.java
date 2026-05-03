package com.example.order;

import org.springframework.stereotype.Service;

@Service
public class LocalInventoryClient implements InventoryClient {
    @Override
    public void reserve(long orderId) {
        // A tiny in-process dependency call keeps the demo close to a real order submission path.
    }
}
