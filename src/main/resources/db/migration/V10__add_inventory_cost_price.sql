-- V10: Giá vốn cho sản phẩm kho nhà (AUTO/MANUAL), giá vốn theo từng tài khoản nhập kho,
-- và giá vốn chốt cứng tại thời điểm bán trên đơn hàng & dòng sản phẩm.
-- Mỗi lệnh ALTER TABLE chỉ chứa 1 thao tác ADD COLUMN để tương thích hoàn toàn với TiDB Cloud Serverless.

ALTER TABLE `product` ADD COLUMN `cost_price` DECIMAL(19, 2) NULL;

ALTER TABLE `account` ADD COLUMN `cost_price` DECIMAL(19, 2) NULL;

ALTER TABLE `order_table` ADD COLUMN `cost_total` DECIMAL(19, 2) NULL;

ALTER TABLE `order_item` ADD COLUMN `cost_total` DECIMAL(19, 2) NULL;

-- Backfill giá vốn đã ghi nhận từ nguồn API (Dropship / Buff Token) cho các đơn cũ
UPDATE `order_table`
SET `cost_total` = `supplier_cost_total`
WHERE `supplier_cost_total` IS NOT NULL AND `cost_total` IS NULL;

UPDATE `order_item` oi
JOIN `order_table` o ON oi.`order_id` = o.`id`
JOIN (
    SELECT `order_id`
    FROM `order_item`
    GROUP BY `order_id`
    HAVING COUNT(*) = 1
) single_oi ON single_oi.`order_id` = oi.`order_id`
SET oi.`cost_total` = o.`supplier_cost_total`
WHERE o.`supplier_cost_total` IS NOT NULL AND oi.`cost_total` IS NULL;
