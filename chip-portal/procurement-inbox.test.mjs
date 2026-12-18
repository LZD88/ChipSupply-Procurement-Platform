import test from 'node:test';
import assert from 'node:assert/strict';
import { procurementInbox, readInboxPage } from './procurement-inbox.js';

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

test('仅同一待办分类翻页复用其余计数，刷新或切换分类取新数据', async () => {
  const requests = [];
  const totals = {approval:23,overdue:2,shortage:0,discrepancy:4};
  const fetchPage = async url => {
    const query=new URL(url,'https://erp.invalid').searchParams;
    const kind=query.get('kind'), partial=query.get('includeAllCounts')==='false';
    requests.push(partial);
    return {kind,total:totals[kind],counts:partial ? {[kind]:totals[kind]} : {...totals}};
  };
  const first=await readInboxPage(fetchPage,'approval',1);
  totals.approval=22;
  totals.shortage=5;
  const second=await readInboxPage(fetchPage,'approval',2,first);
  assert.deepEqual(second.counts,{approval:22,overdue:2,shortage:0,discrepancy:4});
  assert.equal(first.counts.approval,23);
  assert.deepEqual((await readInboxPage(fetchPage,'shortage',1,second)).counts,totals);
  assert.deepEqual((await readInboxPage(fetchPage,'approval',2)).counts,totals);
  assert.deepEqual(requests,[false,true,false,false]);
});
