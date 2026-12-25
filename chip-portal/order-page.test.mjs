import test from 'node:test';
import assert from 'node:assert/strict';
import {orderPartPage, inventoryPage, overviewWarnings} from './order-submission.js';

test('首页预警总数和四条预览来自同一次分页查询', async () => {
  const calls = [];
  const page = await overviewWarnings(async url => {
    const {pathname, searchParams} = new URL(url, 'https://erp.invalid');
    calls.push(pathname);
    assert.equal(searchParams.get('warningOnly'), 'true');
    assert.equal(searchParams.get('current'), '1');
    return {total:10000, records:Array.from({length:Number(searchParams.get('size'))}, (_, i)=>({id:i+1}))};
  });
  assert.deepEqual(calls, ['/inventory/page']);
  assert.equal(page.total, 10000);
  assert.equal(page.records.length, 4);
});

test('ten thousand parts load one page, one exact item or one search page per action', async () => {
  const calls = [];
  const catalog = Array.from({length:10000}, (_, i) => ({id: i+1, name: '芯片 '+(i+1)}));
  async function api(path) {
    calls.push(path);
    if (path.startsWith('/parts/get/')) return catalog[Number(path.split('/').pop())-1];
    const q = new URL(path, 'https://erp.invalid').searchParams;
    const matches = catalog.filter(p => p.name.includes(q.get('name')));
    const size = Number(q.get('size')), start = (Number(q.get('current'))-1)*size;
    return {current:Number(q.get('current')), records: matches.slice(start, start+size), pages: Math.ceil(matches.length/size)};
  }
  const first = await orderPartPage(api);
  assert.equal(first.records.length,20);
  assert.equal(first.pages,500);
  assert.equal((await orderPartPage(api,{id:10000})).records[0].id,10000);
  assert.equal((await orderPartPage(api,{name:'芯片 9',current:2})).records[0].id,909);
  assert.equal(calls.length,3);
});
test('warning search and paging use a single request',async () => {
  const calls = [];
  await inventoryPage(url=>calls.push(new URL(url,'https://erp.invalid')),
    {warningOnly:true,page:3,search:'ESP 32'});
  assert.equal(calls.length,1);
  assert.deepEqual(Object.fromEntries(calls[0].searchParams),
    {warningOnly:'true',current:'3',size:'10',partName:'ESP 32'});
});
