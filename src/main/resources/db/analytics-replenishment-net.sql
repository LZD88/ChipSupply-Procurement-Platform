WITH parameters AS (
    SELECT CAST(:now AS DATETIME(6)) AS nowTime, DATE(:now) AS asOfDate
), materials AS (
    SELECT p.id AS partId, p.part_code AS partCode, p.name AS partName, p.model, p.supplier_id AS supplierId,
           COALESCE(s.name,'未关联供应商') AS supplierName, i.current_quantity AS currentQuantity,
           GREATEST(COALESCE(i.safety_stock,0), COALESCE(p.stock_warning_value,0)) AS safetyStock,
           GREATEST(1, COALESCE(p.lead_time_days,0)) AS leadTimeDays,
           LEAST(GREATEST(1, COALESCE(p.lead_time_days,0)) + 30, 365) AS horizonDays,
           GREATEST(1, COALESCE(p.min_order_quantity,0)) AS moq, p.purchase_price AS price,
           t.nowTime, t.asOfDate
    FROM inventory i JOIN part p ON p.id=i.part_id AND p.deleted=0
    LEFT JOIN supplier s ON s.id=p.supplier_id AND s.deleted=0
    CROSS JOIN parameters t
    WHERE i.deleted=0 /* target-part */
), purchase_history AS (
    SELECT f.partId, SUM(d.quantity) AS historyQuantity
    FROM materials f JOIN order_detail d ON d.part_id=f.partId AND d.deleted=0
    JOIN purchase_order o ON o.id=d.order_id AND o.deleted=0 AND o.status=4
    WHERE o.order_time >= DATE_SUB(f.nowTime, INTERVAL 180 DAY) AND o.order_time <= f.nowTime
    GROUP BY f.partId
), outbound_events AS (
    SELECT f.partId, DATE(e.occurred_at) AS occurredDate,
           CASE WHEN JSON_VALID(e.payload_json) THEN JSON_EXTRACT(e.payload_json,'$.quantity') END AS quantity
    FROM materials f JOIN business_event e ON e.aggregate_id=CAST(f.partId AS CHAR)
    WHERE e.event_type='INVENTORY_OUTBOUND' AND e.aggregate_type='PART' AND e.status='COMPLETED'
      AND e.occurred_at >= DATE_SUB(f.asOfDate, INTERVAL 180 DAY) AND e.occurred_at < f.asOfDate
), outbound_history AS (
    SELECT partId, COUNT(DISTINCT occurredDate) AS outboundDates, MIN(occurredDate) AS firstOutboundDate,
           SUM(CAST(JSON_UNQUOTE(quantity) AS DECIMAL(30,0))) AS outboundQuantity
    FROM outbound_events
    WHERE JSON_TYPE(quantity)='INTEGER'
      AND CAST(JSON_UNQUOTE(quantity) AS DECIMAL(30,0)) BETWEEN 1 AND 2147483647
    GROUP BY partId
), demand_history AS (
    SELECT f.*, COALESCE(h.historyQuantity,0) AS historyQuantity,
           COALESCE(u.outboundDates,0) AS outboundDates, COALESCE(u.outboundQuantity,0) AS outboundQuantity,
           COALESCE(DATEDIFF(f.asOfDate,u.firstOutboundDate),0) AS observedOutboundDays
    FROM materials f LEFT JOIN purchase_history h ON h.partId=f.partId
    LEFT JOIN outbound_history u ON u.partId=f.partId
), demand AS (
    SELECT d.*,
           CAST(CASE WHEN outboundDates>=3 AND observedOutboundDays>=30 THEN outboundQuantity*1.00000000/observedOutboundDays
                     WHEN historyQuantity>0 THEN historyQuantity*1.00000000/180
                     ELSE GREATEST(1,safetyStock*1.00000000/30) END AS DECIMAL(26,8)) AS demandPerDay,
           CASE WHEN outboundDates>=3 AND observedOutboundDays>=30 THEN 'OUTBOUND'
                WHEN historyQuantity>0 THEN 'PURCHASE_HISTORY' ELSE 'SAFETY_STOCK_DEFAULT' END AS demandSource
    FROM demand_history d
), open_order_lines AS (
    SELECT f.partId, d.id AS orderDetailId, d.quantity, f.nowTime,
           DATEDIFF(o.expected_delivery_date,f.asOfDate) AS arrivalDay
    FROM materials f JOIN order_detail d ON d.part_id=f.partId AND d.deleted=0
    JOIN purchase_order o ON o.id=d.order_id AND o.deleted=0 AND o.status IN (2,3)
    WHERE d.quantity>0 AND o.order_time<=f.nowTime
), received_by_line AS (
    SELECT o.orderDetailId, SUM(l.quantity) AS quantity
    FROM open_order_lines o JOIN goods_receipt_batch_line l ON l.order_detail_id=o.orderDetailId
    JOIN goods_receipt_batch b ON b.id=l.batch_id AND b.received_at<=o.nowTime
    GROUP BY o.orderDetailId
), commitments AS (
    SELECT o.partId, o.arrivalDay, SUM(o.quantity-COALESCE(r.quantity,0)) AS quantity
    FROM open_order_lines o LEFT JOIN received_by_line r ON r.orderDetailId=o.orderDetailId
    WHERE o.quantity>COALESCE(r.quantity,0)
    GROUP BY o.partId, o.arrivalDay
), commitment_summary AS (
    SELECT c.partId,
           SUM(CASE WHEN c.arrivalDay BETWEEN 0 AND f.horizonDays THEN c.quantity ELSE 0 END) AS inTransitQuantity,
           SUM(CASE WHEN c.arrivalDay<0 THEN c.quantity ELSE 0 END) AS overdueInboundQuantity,
           SUM(CASE WHEN c.arrivalDay IS NULL THEN c.quantity ELSE 0 END) AS undatedInboundQuantity,
           SUM(CASE WHEN c.arrivalDay>f.horizonDays THEN c.quantity ELSE 0 END) AS laterInboundQuantity
    FROM commitments c JOIN materials f ON f.partId=c.partId
    GROUP BY c.partId
), checkpoints AS (
    SELECT f.partId, 0 AS arrivalDay, COALESCE(c.quantity,0) AS quantity
    FROM materials f LEFT JOIN commitments c ON c.partId=f.partId AND c.arrivalDay=0
    UNION ALL
    SELECT c.partId, c.arrivalDay, c.quantity FROM commitments c JOIN materials f ON f.partId=c.partId
    WHERE c.arrivalDay BETWEEN 1 AND f.horizonDays
), intervals AS (
    SELECT c.partId, c.arrivalDay,
           COALESCE(LEAD(c.arrivalDay) OVER w-1,d.horizonDays) AS endDay,
           d.currentQuantity+SUM(c.quantity) OVER w AS stockBeforeConsumption
    FROM checkpoints c JOIN demand d ON d.partId=c.partId
    WINDOW w AS (PARTITION BY c.partId ORDER BY c.arrivalDay)
), thresholds AS (
    SELECT i.partId, i.arrivalDay, i.endDay,
           CASE WHEN i.stockBeforeConsumption<0 THEN i.arrivalDay
                ELSE GREATEST(i.arrivalDay, (i.stockBeforeConsumption DIV d.demandPerDay)+1) END AS shortageDay,
           CASE WHEN i.stockBeforeConsumption<d.safetyStock THEN i.arrivalDay
                ELSE GREATEST(i.arrivalDay, ((i.stockBeforeConsumption-d.safetyStock) DIV d.demandPerDay)+1) END AS safetyBreachDay,
           CASE WHEN i.endDay>=d.leadTimeDays
                THEN GREATEST(0, CEIL(d.safetyStock-i.stockBeforeConsumption+d.demandPerDay*i.endDay)) ELSE 0 END AS netGap,
           CASE WHEN i.arrivalDay<d.leadTimeDays
                THEN GREATEST(0, CEIL(d.safetyStock-i.stockBeforeConsumption+d.demandPerDay*LEAST(i.endDay,d.leadTimeDays-1))) ELSE 0 END AS earlyGap
    FROM intervals i JOIN demand d ON d.partId=i.partId
), projection AS (
    SELECT partId, MIN(CASE WHEN shortageDay<=endDay THEN shortageDay END) AS firstShortageDay,
           MIN(CASE WHEN safetyBreachDay<=endDay THEN safetyBreachDay END) AS firstSafetyBreachDay,
           MAX(netGap) AS netGap, MAX(earlyGap) AS earlyGapQuantity
    FROM thresholds GROUP BY partId
), recommendations AS (
    SELECT d.*, p.firstShortageDay, p.firstSafetyBreachDay, p.earlyGapQuantity,
           CEIL(p.netGap/d.moq)*d.moq AS recommendedQuantity,
           CASE WHEN d.currentQuantity<d.safetyStock OR p.firstSafetyBreachDay<=d.leadTimeDays THEN 'HIGH'
                WHEN p.firstSafetyBreachDay IS NOT NULL THEN 'MEDIUM' ELSE 'LOW' END AS riskLevel
    FROM demand d JOIN projection p ON p.partId=d.partId
)
/* replenishment-result */
SELECT r.partId,r.partCode,r.partName,r.model,r.supplierId,r.supplierName,r.currentQuantity,r.safetyStock,r.leadTimeDays,r.moq,
       r.asOfDate,r.horizonDays,ROUND(r.demandPerDay,2) AS dailyDemand,r.demandPerDay AS _demandPerDay,
       COALESCE(r.firstShortageDay,r.horizonDays) AS coverageDays,
       CEIL(r.demandPerDay*r.leadTimeDays+r.safetyStock) AS reorderPoint,
       r.recommendedQuantity,ROUND(COALESCE(r.price,0)*r.recommendedQuantity,2) AS estimatedAmount,
       r.riskLevel,CASE r.riskLevel WHEN 'HIGH' THEN 90 WHEN 'MEDIUM' THEN 65 ELSE 10 END AS riskScore,
       DATE_ADD(r.asOfDate, INTERVAL r.firstShortageDay DAY) AS firstShortageDate,
       DATE_ADD(r.asOfDate, INTERVAL r.firstSafetyBreachDay DAY) AS firstSafetyBreachDate,
       r.historyQuantity,r.outboundQuantity,r.outboundDates,r.observedOutboundDays,r.demandSource,r.earlyGapQuantity,
       COALESCE(c.inTransitQuantity,0) AS inTransitQuantity, COALESCE(c.overdueInboundQuantity,0) AS overdueInboundQuantity,
       COALESCE(c.undatedInboundQuantity,0) AS undatedInboundQuantity, COALESCE(c.laterInboundQuantity,0) AS laterInboundQuantity,
       COALESCE(c.overdueInboundQuantity,0)+COALESCE(c.undatedInboundQuantity,0) AS uncertainInboundQuantity
FROM recommendations r LEFT JOIN commitment_summary c ON c.partId=r.partId
