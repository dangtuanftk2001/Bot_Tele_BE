-- V19: Shared warehouse pool for AUTO products (1 manual/AUTO account pool shared across multiple product packages)
ALTER TABLE product
    ADD COLUMN shared_stock_product_id BIGINT NULL;

CREATE INDEX idx_product_shared_stock_product_id ON product (shared_stock_product_id);
