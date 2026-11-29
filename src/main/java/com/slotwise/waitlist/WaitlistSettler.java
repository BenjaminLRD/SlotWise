package com.slotwise.waitlist;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.slotwise.reservation.WaitlistHook;

/** Connects the reservation engine's transactions to the queue (see {@link WaitlistHook}). */
@Component
class WaitlistSettler implements WaitlistHook {

    private final PromotionEngine engine;
    private final WaitlistOperations operations;

    WaitlistSettler(PromotionEngine engine, WaitlistOperations operations) {
        this.engine = engine;
        this.operations = operations;
    }

    @Override
    public void settle(UUID resourceId) {
        engine.settle(resourceId);
    }

    @Override
    public void settleInNewTransaction(UUID resourceId) {
        operations.settleResource(resourceId);
    }
}
