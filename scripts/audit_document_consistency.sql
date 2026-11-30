-- Read-only check. Run against the selected database; does not repair data.
SELECT o.id AS order_id,o.order_number,o.status,
       o.total_amount,COALESCE(d.quantity,0) AS ordered_quantity,
       r.received_quantity,r.received_amount,
       CASE WHEN r.id IS NULL THEN 'MISSING_RECEIPT' ELSE 'RECEIPT_ORDER_MISMATCH' END AS reason
FROM purchase_order o
LEFT JOIN (SELECT order_id,SUM(quantity) AS quantity FROM order_detail WHERE deleted=0 GROUP BY order_id) d ON d.order_id=o.id
LEFT JOIN goods_receipt r ON r.order_id=o.id
WHERE o.deleted=0 AND o.status=4 AND
      (r.id IS NULL OR r.received_quantity<>COALESCE(d.quantity,0) OR ABS(r.received_amount-o.total_amount)>1.00)
ORDER BY o.id;
