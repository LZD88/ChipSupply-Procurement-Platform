WITH history AS (
 SELECT od.part_id,SUM(od.quantity) AS history_quantity
 FROM purchase_order o JOIN order_detail od ON od.order_id=o.id AND od.deleted=0
 WHERE o.deleted=0 AND o.status=4 AND o.order_time>=DATE_SUB(CAST(:now AS DATETIME),INTERVAL 180 DAY)
 GROUP BY od.part_id
), facts AS (
 SELECT p.id AS partId,p.part_code AS partCode,p.name AS partName,p.model,p.supplier_id AS supplierId,
 COALESCE(s.name,'未关联供应商') AS supplierName,i.current_quantity AS currentQuantity,
 GREATEST(COALESCE(i.safety_stock,0),COALESCE(p.stock_warning_value,0)) AS safetyStock,
 GREATEST(1,COALESCE(p.lead_time_days,0)) AS leadTimeDays,
 GREATEST(1,COALESCE(p.min_order_quantity,0)) AS moq,p.purchase_price AS price,
 COALESCE(h.history_quantity,0) AS historyQuantity
 FROM inventory i JOIN part p ON p.id=i.part_id AND p.deleted=0
 LEFT JOIN supplier s ON s.id=p.supplier_id AND s.deleted=0 LEFT JOIN history h ON h.part_id=p.id
 WHERE i.deleted=0
), demand AS (
 SELECT facts.*,IF(historyQuantity>0,historyQuantity/180.0,GREATEST(1.0,safetyStock/30.0)) AS demand FROM facts
), points AS (
 SELECT demand.*,currentQuantity/demand AS coverage,CEIL(demand*leadTimeDays+safetyStock) AS reorderPoint FROM demand
), quantities AS (
 SELECT points.*,GREATEST(0,CEIL(reorderPoint+demand*30)-currentQuantity) AS rawQuantity,
 CASE WHEN currentQuantity<=safetyStock OR coverage<=leadTimeDays THEN 'HIGH'
 WHEN coverage<=leadTimeDays+15 OR currentQuantity<=reorderPoint THEN 'MEDIUM' ELSE 'LOW' END AS riskLevel FROM points
)
SELECT partId,partCode,partName,model,supplierId,supplierName,currentQuantity,safetyStock,leadTimeDays,reorderPoint,
 ROUND(demand,1) AS dailyDemand,ROUND(coverage,1) AS coverageDays,
 CEIL(rawQuantity/moq)*moq AS recommendedQuantity,ROUND(COALESCE(price,0)*CEIL(rawQuantity/moq)*moq,2) AS estimatedAmount,
 riskLevel,CASE WHEN riskLevel='HIGH' THEN 90 WHEN riskLevel='MEDIUM' THEN 65 WHEN rawQuantity=0 THEN 10 ELSE 25 END AS riskScore,
 historyQuantity,coverage AS _coverage,
 IF(historyQuantity>0,'近180天已完成采购量代理','无采购历史，使用安全库存默认需求') AS demandBasis
FROM quantities
