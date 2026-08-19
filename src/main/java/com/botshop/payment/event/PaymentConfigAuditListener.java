package com.botshop.payment.event;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
public class PaymentConfigAuditListener {

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPaymentConfigCommitted(PaymentConfigChangedEvent event) {
        log.info("PAYMENT_CONFIG_SENSITIVE_UPDATE_SUCCESS actor={} configId={} changedFields={}",
                event.actor(), event.configId(), event.changedFields());
    }
}
