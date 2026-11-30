WITH parts AS (
 SELECT supplier_id,COUNT(*) AS partCount,AVG(lead_time_days) AS averageLeadTime FROM part WHERE deleted=0 GROUP BY supplier_id
), last_logistics AS (
 SELECT l.* FROM logistics l JOIN (SELECT order_id,MAX(id) AS id FROM logistics WHERE deleted=0 GROUP BY order_id) x ON l.id=x.id
), related AS (
 SELECT DISTINCT p.supplier_id,od.order_id FROM order_detail od JOIN part p ON p.id=od.part_id AND p.deleted=0
 WHERE od.deleted=0
), deliveries AS (
 SELECT r.supplier_id,COUNT(*) AS orderCount,
 SUM(o.status=4 AND o.expected_delivery_date IS NOT NULL) AS completed,
 SUM(o.status=4 AND o.expected_delivery_date IS NOT NULL AND COALESCE(o.actual_delivery_date,DATE(l.actual_arrival_time))<=o.expected_delivery_date) AS onTime,
 SUM(COALESCE(l.status,0)=4) AS abnormal
 FROM related r JOIN purchase_order o ON o.id=r.order_id AND o.deleted=0 LEFT JOIN last_logistics l ON l.order_id=o.id
 GROUP BY r.supplier_id
), facts AS (
 SELECT s.id AS supplierId,s.supplier_code AS supplierCode,s.name AS supplierName,s.credit_rating AS creditRating,s.status,
 COALESCE(p.partCount,0) AS partCount,COALESCE(d.orderCount,0) AS orderCount,
 COALESCE(p.averageLeadTime,0) AS averageLead,COALESCE(d.abnormal,0) AS abnormalLogisticsCount,
 IF(COALESCE(d.completed,0)=0,1.0,COALESCE(d.onTime,0)/d.completed) AS onTimeFraction,
 CASE UPPER(s.credit_rating) WHEN 'A' THEN 8 WHEN 'B' THEN 28 WHEN 'C' THEN 58 WHEN 'D' THEN 88 ELSE 55 END AS credit,
 IF(s.status=1,0,100) AS cooperation,CASE WHEN COALESCE(p.partCount,0)<=1 THEN 70 WHEN p.partCount=2 THEN 45 ELSE 20 END AS concentration
 FROM supplier s LEFT JOIN parts p ON p.supplier_id=s.id LEFT JOIN deliveries d ON d.supplier_id=s.id WHERE s.deleted=0
), dimensions AS (
 SELECT facts.*,FLOOR((1-onTimeFraction)*100+0.5) AS delivery,
 FLOOR(LEAST(100,GREATEST(0,(averageLead-5)*5))) AS leadTime FROM facts
), scored AS (
 SELECT dimensions.*,LEAST(100,GREATEST(IF(status=1,0,75),
 FLOOR(credit*.25+delivery*.35+leadTime*.15+cooperation*.15+concentration*.10+LEAST(20,abnormalLogisticsCount*10)+0.5))) AS riskScore
 FROM dimensions
)
SELECT supplierId,supplierCode,supplierName,creditRating,status,partCount,orderCount,
 ROUND(onTimeFraction*100,1) AS onTimeRate,ROUND(averageLead,1) AS averageLeadTimeDays,abnormalLogisticsCount,
 riskScore,CASE WHEN riskScore>=60 THEN 'HIGH' WHEN riskScore>=35 THEN 'MEDIUM' ELSE 'LOW' END AS riskLevel,
 credit AS _credit,delivery AS _delivery,leadTime AS _leadTime,cooperation AS _cooperation,concentration AS _concentration,
 onTimeFraction AS _onTimeFraction
FROM scored
