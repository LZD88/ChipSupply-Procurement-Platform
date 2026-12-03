WITH details AS (
 SELECT od.order_id,SUM(od.quantity) AS quantity,MIN(s.name) AS supplierName FROM order_detail od
 LEFT JOIN part p ON p.id=od.part_id LEFT JOIN supplier s ON s.id=p.supplier_id
 WHERE od.deleted=0 /* single-order-detail */ GROUP BY od.order_id
), facts AS (
 SELECT o.id AS orderId,o.order_number AS orderNumber,o.status AS orderStatus,o.total_amount AS orderAmount,o.order_time AS orderTime,
 COALESCE(d.quantity,0) AS orderQuantity,d.supplierName,
 gr.id AS receiptId,gr.receipt_number AS receiptNumber,gr.received_quantity AS receivedQuantity,gr.received_amount AS receivedAmount,gr.received_at AS receivedAt,gr.status AS receiptStatus,
 si.id AS invoiceId,si.invoice_number AS invoiceNumber,si.invoice_quantity AS invoiceQuantity,si.invoice_amount AS invoiceAmount,si.invoice_date AS invoiceDate,si.status AS invoiceStatus
 FROM purchase_order o LEFT JOIN details d ON d.order_id=o.id LEFT JOIN goods_receipt gr ON gr.order_id=o.id
 LEFT JOIN supplier_invoice si ON si.order_id=o.id WHERE o.deleted=0 AND o.status<>5 /* single-order */
)
SELECT facts.*,IF(invoiceId IS NULL,0,invoiceAmount-orderAmount) AS amountDifference,
 CASE WHEN receiptId IS NULL OR invoiceId IS NULL OR receiptStatus='PARTIAL' THEN 'WAITING'
 WHEN orderQuantity<>receivedQuantity OR receivedQuantity<>invoiceQuantity OR ABS(receivedAmount-orderAmount)>1.00 OR ABS(invoiceAmount-orderAmount)>1.00
 THEN 'DISCREPANCY' ELSE 'MATCHED' END AS matchStatus
FROM facts
