-- 0.1.0 时只能整单退款，退款后订单状态为 REFUNDED，但当时还没有 refunded_amount 列（V5 加列时默认 0）。
-- 补上这些订单的已退金额，运营报表和“还可退金额”才正确。只更新数据，不改表结构。
UPDATE customer_order SET refunded_amount = total WHERE status = 'REFUNDED' AND refunded_amount = 0;
