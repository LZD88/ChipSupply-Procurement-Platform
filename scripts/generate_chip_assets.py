"""从统一业务目录生成 SQL 与可抓取报价页；无网络或数据库操作。"""
from pathlib import Path
from decimal import Decimal
import argparse
import html
import json
import re

ROOT = Path(__file__).resolve().parents[1]

class SQL(str):
    pass

def quote(value):
    if isinstance(value, SQL): return str(value)
    if value is None: return 'NULL'
    if isinstance(value, (int, float, Decimal)): return str(value)
    return "'" + str(value).replace("'", "''") + "'"

def insert(table, row):
    columns = ', '.join(f'`{key}`' for key in row)
    values = ', '.join(quote(v) for v in row.values())
    return f'INSERT INTO `{table}` ({columns}) VALUES ({values}) ON DUPLICATE KEY UPDATE id=id;'

def migration_order(path):
    version = path.name[1:].split('__', 1)[0]
    return tuple(int(part) if part.isdigit() else part for part in re.split(r'[._-]', version))

def generate(quote_base_url='http://host.docker.internal:8082'):
    data = json.loads((ROOT / 'docs/chip_catalog.json').read_text(encoding='utf-8'))
    seed = ['-- 自动生成：python3 scripts/generate_chip_assets.py；重复导入不覆盖已有业务记录。']
    for i, (name, role) in enumerate([('系统管理员', 'admin'), ('采购专员', 'purchase'), ('仓储专员', 'warehouse')], 1):
        seed.append(insert('user', dict(id=i, username=f'ops_user_{i}', password='DISABLED_SEED_ACCOUNT', real_name=name, role=role, department='供应链运营中心', email=f'user{i}@chipsupply.example', status=1)))
    for s in data['suppliers']:
        seed.append(insert('supplier', dict(id=s['id'], supplier_code=s['code'], name=s['name'], contact_person=f"供应商联系人{s['id']:02}", phone='000-00000000', email=f"supplier{s['id']}@chipsupply.example", address=f"区域供应中心 {s['id']:02}", credit_rating=s['rating'], status=1)))
    fields = {'partCode':'part_code', 'name':'name', 'model':'model', 'specification':'specification', 'unit':'unit', 'supplierId':'supplier_id', 'category':'category', 'purchasePrice':'purchase_price', 'stockWarningValue':'stock_warning_value', 'manufacturer':'manufacturer', 'manufacturerPartNumber':'manufacturer_part_number', 'packageType':'package_type', 'temperatureGrade':'temperature_grade', 'minOrderQuantity':'min_order_quantity', 'leadTimeDays':'lead_time_days'}
    for p in data['parts']:
        row = {'id':p['id'], **{sql:p[key] for key,sql in fields.items()}, 'suggested_retail_price':p['purchasePrice'], 'description':data['dataNotice']}
        seed.append(insert('part', row))
        seed.append(insert('inventory', dict(id=p['id'], part_id=p['id'], current_quantity=p['currentQuantity'], safety_stock=p['safetyStock'], warehouse_location=p['warehouseLocation'], last_inbound_time=SQL('DATE_SUB(NOW(), INTERVAL 3 DAY)'))))
    for i, name in enumerate(['嵌入式方案事业部', '电子制造事业部', '智能传感研发中心'], 1):
        seed.append(insert('customer', dict(id=i, customer_code=f'CS-CUS-{i:03}', name=name, customer_type=i, contact_person='业务联系人', email=f'customer{i}@chipsupply.example', address='区域运营中心')))
    for i in range(1, 73):
        month = (i-1)//12
        p = data['parts'][(i-1)%24]
        age = month * 30 + ((i-1)%12)
        status = [1,2,3,4,4,5][(i-1)%6] if month == 0 else 4
        qty = p['minOrderQuantity'] * (2 + i%4)
        price = (Decimal(str(p['purchasePrice'])) * (Decimal('1') + Decimal(month)/100)).quantize(Decimal('.01'))
        ordered = SQL(f'DATE_SUB(CURDATE(), INTERVAL {age} DAY)')
        expected = SQL(f'DATE_ADD({ordered}, INTERVAL {p["leadTimeDays"]} DAY)')
        actual = SQL(f'DATE_SUB(CURDATE(), INTERVAL {max(0, age-7)} DAY)') if status == 4 else None
        seed.append(insert('purchase_order', dict(id=i, order_number=f'CS-PO-{i:04}', total_amount=price*qty, status=status, order_time=ordered, expected_delivery_date=expected, actual_delivery_date=actual, created_by=2, remark=f'芯片采购 / {p["model"]} / 第{month+1}批', create_time=ordered)))
        seed.append(insert('order_detail', dict(id=i, order_id=i, part_id=p['id'], quantity=qty, unit_price=price, remark='芯片采购业务数据', create_time=ordered)))
        if status in (3,4):
            seed.append(insert('logistics', dict(id=i, order_id=i, logistics_company='芯达供应链物流', tracking_number=f'CS-ESD-{i:05}', status=3 if status==4 else 2, ship_time=ordered, actual_arrival_time=actual, receiver='仓储专员', remark='防静电袋 / 干燥剂 / 密封交接')))
    seed.append("""INSERT IGNORE INTO `goods_receipt`
(`receipt_number`,`order_id`,`received_quantity`,`received_amount`,`received_at`,`warehouse_location`,`receiver`,`status`,`remark`)
SELECT CONCAT('GR-', LPAD(o.id, 6, '0')), o.id,
       SUM(od.quantity) - IF(MOD(o.id, 11)=0, GREATEST(1,FLOOR(SUM(od.quantity)*0.03)), 0),
       ROUND(o.total_amount - IF(MOD(o.id,11)=0,o.total_amount*0.03,0),2),
       COALESCE(CONCAT(o.actual_delivery_date,' 10:00:00'), DATE_ADD(o.order_time, INTERVAL 7 DAY)),
       'ESD-A / 验收区', '仓储专员', 'CONFIRMED', IF(MOD(o.id,11)=0,'到货短装，等待供应商补发','数量与外观验收完成')
FROM purchase_order o JOIN order_detail od ON od.order_id=o.id WHERE o.status=4 AND o.deleted=0 AND od.deleted=0 GROUP BY o.id;

INSERT IGNORE INTO `supplier_invoice`
(`invoice_number`,`order_id`,`supplier_id`,`invoice_quantity`,`invoice_amount`,`invoice_date`,`tax_rate`,`status`,`remark`)
SELECT CONCAT('INV-', LPAD(o.id, 8, '0')), o.id, MIN(p.supplier_id), SUM(od.quantity),
       ROUND(o.total_amount + IF(MOD(o.id,13)=0,88.00,0),2), COALESCE(o.actual_delivery_date, DATE(o.order_time)),
       13.00, 'RECEIVED', IF(MOD(o.id,13)=0,'发票金额包含额外费用，待采购复核','电子专票已接收')
FROM purchase_order o JOIN order_detail od ON od.order_id=o.id JOIN part p ON p.id=od.part_id
WHERE o.status=4 AND o.deleted=0 AND od.deleted=0 GROUP BY o.id;

INSERT IGNORE INTO `business_event`
(`event_id`,`trace_id`,`event_type`,`aggregate_type`,`aggregate_id`,`order_id`,`actor`,`source`,`status`,`summary`,`payload_json`,`occurred_at`)
SELECT CONCAT('EVT-SEED-CREATE-',o.id),CONCAT('TRACE-PO-',LPAD(o.id,6,'0')),'PURCHASE_ORDER_CREATED','PURCHASE_ORDER',CAST(o.id AS CHAR),o.id,'procurement_agent','procurement-service','COMPLETED',CONCAT('采购订单 ',o.order_number,' 已创建'),'{}',o.order_time FROM purchase_order o WHERE o.deleted=0;
INSERT IGNORE INTO `business_event`
(`event_id`,`trace_id`,`event_type`,`aggregate_type`,`aggregate_id`,`order_id`,`actor`,`source`,`status`,`summary`,`payload_json`,`occurred_at`)
SELECT CONCAT('EVT-SEED-RECEIPT-',o.id),CONCAT('TRACE-PO-',LPAD(o.id,6,'0')),'GOODS_RECEIPT_CONFIRMED','PURCHASE_ORDER',CAST(o.id AS CHAR),o.id,'ops_user_3','warehouse-service','COMPLETED',CONCAT('订单 ',o.order_number,' 完成到货验收'),'{}',gr.received_at FROM purchase_order o JOIN goods_receipt gr ON gr.order_id=o.id WHERE o.status=4 AND o.deleted=0;
INSERT IGNORE INTO `business_event`
(`event_id`,`trace_id`,`event_type`,`aggregate_type`,`aggregate_id`,`order_id`,`actor`,`source`,`status`,`summary`,`payload_json`,`occurred_at`)
SELECT CONCAT('EVT-SEED-INVOICE-',o.id),CONCAT('TRACE-PO-',LPAD(o.id,6,'0')),'SUPPLIER_INVOICE_RECEIVED','PURCHASE_ORDER',CAST(o.id AS CHAR),o.id,'ops_user_1','finance-service','COMPLETED',CONCAT('订单 ',o.order_number,' 已接收供应商发票'),'{}',CONCAT(si.invoice_date,' 14:00:00') FROM purchase_order o JOIN supplier_invoice si ON si.order_id=o.id WHERE o.status=4 AND o.deleted=0;
INSERT IGNORE INTO `business_event`
(`event_id`,`trace_id`,`event_type`,`aggregate_type`,`aggregate_id`,`order_id`,`actor`,`source`,`status`,`summary`,`payload_json`,`occurred_at`)
SELECT CONCAT('EVT-SEED-WORKFLOW-',o.id),CONCAT('TRACE-PO-',LPAD(o.id,6,'0')),'ORDER_STATUS_CHANGED','PURCHASE_ORDER',CAST(o.id AS CHAR),o.id,'ops_user_2','workflow-service','COMPLETED',CONCAT('订单 ',o.order_number,' 已完成审批并进入采购执行'),'{}',DATE_ADD(o.order_time,INTERVAL 1 DAY) FROM purchase_order o WHERE o.status=4 AND o.deleted=0;
INSERT IGNORE INTO `business_event`
(`event_id`,`trace_id`,`event_type`,`aggregate_type`,`aggregate_id`,`order_id`,`actor`,`source`,`status`,`summary`,`payload_json`,`occurred_at`)
SELECT CONCAT('EVT-SEED-INVENTORY-',o.id),CONCAT('TRACE-PO-',LPAD(o.id,6,'0')),'INVENTORY_INBOUND','PURCHASE_ORDER',CAST(o.id AS CHAR),o.id,'ops_user_3','inventory-service','COMPLETED',CONCAT('订单 ',o.order_number,' 对应物料已更新可用库存'),'{}',DATE_ADD(gr.received_at,INTERVAL 5 MINUTE) FROM purchase_order o JOIN goods_receipt gr ON gr.order_id=o.id WHERE o.status=4 AND o.deleted=0;""")
    seed.append("")
    seed.append("INSERT IGNORE INTO chip_dataset(version) VALUES ('chip-supply-v3');")
    seed_sql = '\n'.join(seed)+'\n'
    (ROOT/'src/main/resources/db/seed.sql').write_text(seed_sql, encoding='utf-8')
    migrations=sorted((ROOT/'src/main/resources/db/migration').glob('V*.sql'), key=migration_order)
    schema='\n'.join(path.read_text(encoding='utf-8') for path in migrations)
    exported='-- 芯链 · 芯片采购协同平台完整演示导入（结构 + 合成业务数据）。仅操作新的 chip_supply_db；生产环境只执行 db/migration。\nCREATE DATABASE IF NOT EXISTS chip_supply_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;\nUSE chip_supply_db;\n'+schema+'\nSTART TRANSACTION;\n'+seed_sql+'COMMIT;\n'
    for name in ['docs/database_schema.sql']:
        (ROOT/name).write_text(exported, encoding='utf-8')
    quotes=ROOT/'chip-portal/quotes';quotes.mkdir(parents=True,exist_ok=True)
    mappings=[]
    for p in data['parts']:
        s=next(s for s in data['suppliers'] if s['id']==p['supplierId'])
        rows={'制造商料号':p['manufacturerPartNumber'],'制造商':p['manufacturer'],'封装':p['packageType'],'参数':p['specification'],'温度等级':p['temperatureGrade'],'最小起订量':str(p['minOrderQuantity'])+' 片','标准交期':str(p['leadTimeDays'])+' 天','供应商':s['name'],'供应商编码':s['code'],'ERP 物料编码':p['partCode'],'价格口径':'人民币 / 片 / 采购参考单价；不含运费，未单独计算税额'}
        table=''.join(f'<div><dt>{html.escape(k)}</dt><dd>{html.escape(v)}</dd></div>' for k,v in rows.items())
        page=f'''<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>{p['model']} · {s['name']} · 芯链报价</title><link rel="stylesheet" href="/portal.css"><link rel="icon" href="/chip.svg"></head><body class="quote-body"><main class="quote-sheet"><a class="brand" href="/"><img src="/chip.svg" alt="">芯链 <span>CHIP SUPPLY PLATFORM</span></a><p class="eyebrow">PROCUREMENT QUOTATION / {p['partCode']}</p><h1>{p['name']}</h1><p class="muted">{p['model']} · {p['packageType']}</p><div class="quote-price">¥{p['purchasePrice']:.2f}<small> / 片</small></div><p class="notice">采购参考报价 · 版本 chip-supply-v3 · 已脱敏</p><dl class="spec-list">{table}</dl><p class="muted">{data['dataNotice']} 此页为版本化供应商报价快照；ERP 当前价格请在采购工作台查询。</p><a class="primary" href="/#catalog">返回物料目录 →</a></main></body></html>'''
        (quotes/(p['partCode']+'.html')).write_text(page, encoding='utf-8')
        mappings.append({'part_code':p['partCode'],'part_name':p['name'],'manufacturer_part_number':p['manufacturerPartNumber'],'package_type':p['packageType'],'supplier':s['name'],'url':quote_base_url.rstrip('/')+'/quotes/'+p['partCode']+'.html'})
    print(f'Generated {len(data["parts"])} chip quotations, 72 orders and schema export.')

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--quote-base-url', default='http://host.docker.internal:8082', help='OpenSandbox 内可访问的 Java 服务地址')
    generate(parser.parse_args().quote_base_url)
