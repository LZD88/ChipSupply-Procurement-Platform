WITH last_logistics AS (
 SELECT l.* FROM logistics l JOIN (SELECT order_id,MAX(id) AS id FROM logistics WHERE deleted=0 /* target-logistics */ GROUP BY order_id) x ON l.id=x.id
), first_part AS (
 SELECT d.order_id,MIN(d.id) AS detailId FROM order_detail d WHERE d.deleted=0 /* target-detail */ GROUP BY d.order_id
), facts AS (
 SELECT o.id AS orderId,o.order_number AS orderNumber,o.status,o.total_amount AS totalAmount,
 COALESCE(p.name,'未关联物料') AS partName,o.expected_delivery_date AS expectedDeliveryDate,
 GREATEST(0,TIMESTAMPDIFF(DAY,o.order_time,CAST(:now AS DATETIME))) AS ageDays,
 IF(o.status=1 AND TIMESTAMPDIFF(DAY,o.order_time,CAST(:now AS DATETIME))>=2,1,0) AS approval,
 IF(o.status=2 AND TIMESTAMPDIFF(DAY,o.order_time,CAST(:now AS DATETIME))>=3 AND l.ship_time IS NULL,1,0) AS shipment,
 IF(o.status=3 AND o.expected_delivery_date<DATE(:now),1,0) AS overdue,
 IF(l.status=4,1,0) AS logisticsException,
 IF(o.status=4 AND COALESCE(o.actual_delivery_date,DATE(l.actual_arrival_time))>o.expected_delivery_date,1,0) AS late,
 DATEDIFF(DATE(:now),o.expected_delivery_date) AS overdueDays,
 DATEDIFF(COALESCE(o.actual_delivery_date,DATE(l.actual_arrival_time)),o.expected_delivery_date) AS lateDays
 FROM purchase_order o LEFT JOIN last_logistics l ON l.order_id=o.id
 LEFT JOIN first_part f ON f.order_id=o.id LEFT JOIN order_detail d ON d.id=f.detailId
 LEFT JOIN part p ON p.id=d.part_id AND p.deleted=0 WHERE o.deleted=0 /* target-order */
)
SELECT facts.*,CASE WHEN approval+overdue+logisticsException>0 THEN 'HIGH' WHEN shipment>0 THEN 'MEDIUM' ELSE 'LOW' END AS severity,
 CASE WHEN approval>0 THEN 'APPROVAL_STALLED' WHEN overdue>0 THEN 'DELIVERY_OVERDUE' WHEN logisticsException>0 THEN 'LOGISTICS_EXCEPTION'
 WHEN shipment>0 THEN 'SHIPMENT_MISSING' ELSE 'DELIVERED_LATE' END AS type,
 approval+shipment+overdue+logisticsException+late AS signalCount
FROM facts WHERE approval+shipment+overdue+logisticsException+late>0
