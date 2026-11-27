-- V9: Targeted performance indexes for high-frequency queries (order checkout/history/dashboard,
-- wallet transaction lookup, and FIFO account reservation).
-- Note: One CREATE INDEX statement per index for full TiDB Cloud Serverless compatibility.
-- Skipped indexes already covered by UNIQUE constraints or FK indexes in V1-V8
-- (e.g. wallet_transaction.idempotency_key, payment.order_id, account.order_item_id, product.category_id).

CREATE INDEX `idx_order_customer_status` ON `order_table` (`customer_telegram_id`, `status`);

CREATE INDEX `idx_order_customer_created` ON `order_table` (`customer_telegram_id`, `created_at`);

CREATE INDEX `idx_order_status_created` ON `order_table` (`status`, `created_at`);

CREATE INDEX `idx_order_created_at` ON `order_table` (`created_at`);

CREATE INDEX `idx_wallet_tx_ref_type` ON `wallet_transaction` (`reference_code`, `type`);

CREATE INDEX `idx_account_product_status_id` ON `account` (`product_id`, `status`, `id`);
