import test from 'node:test';
import assert from 'node:assert/strict';
import { procurementInbox } from './procurement-inbox.js';

const render = (kind, item) => procurementInbox({kind, items:[item], counts:{[kind]:1}, total:1}, {
  escapeHtml: value=>String(value).replaceAll('<','&lt;'), num:String, money:String,
  table: (_,rows)=>rows.join(''), analyticsPagination:()=>'', issueButton:(type,id)=>type+'/'+id
});
test('库存缺口打开物料补货建议，不展示订单操作', () => {
  const html=render('shortage',{partId:42,partName:'<demo>',gap:5});
  assert.match(html,/data-replenishment-detail="42"/);
  assert.doesNotMatch(html,/<demo>|data-order=/);
});
test('审批打开订单，逾期和对账分别使用对应的处理入口', () => {
  const order={orderId:7,orderNumber:'PO-7',differences:['diff']};
  assert.match(render('approval',order),/data-order="7"/);
  assert.match(render('overdue',order),/order-anomalies\/7/);
  assert.match(render('discrepancy',order),/reconciliation\/7/);
});
