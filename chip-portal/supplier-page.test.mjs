import test from 'node:test';
import assert from 'node:assert/strict';
import {supplierPage,withSupplierNames} from './supplier-page.js';

test('ten thousand suppliers require one page request for a remote search', async () => {
  const calls = [];
  const api = async path => {
    calls.push(path);
    const query = new URL(path,'https://erp.invalid').searchParams;
    const offset = (Number(query.get('current'))-1)*Number(query.get('size'));
    return {total:10000, records:[{id:offset+1, name:query.get('name')}]};
  };
  const page = await supplierPage(api, 500, ' 上海 & 广州 ');
  assert.deepEqual(page.records, [{id:9981,name:'上海 & 广州'}]);
  assert.equal(calls.length,1);
});

test('supplier labels use one deduplicated lookup and preserve original part order', async () => {
  const calls = [];
  const api = async path => {
    calls.push(new URL(path,'https://erp.invalid').searchParams.get('ids'));
    return [{id:4,name:'Shanghai'},{id:2,name:'Guangzhou'}];
  };
  const records = [2,4,2,null,99,0,-1].map(supplierId=>({supplierId}));
  const page = await withSupplierNames(api,{records,total:10000});
  assert.deepEqual(page.records.slice(0,3).map(x=>x.supplierName),['Guangzhou','Shanghai','Guangzhou']);
  assert.notEqual(page.records[3].supplierName, page.records[4].supplierName);
  assert.equal(page.records[5].supplierName, page.records[4].supplierName);
  assert.equal(page.total,10000);
  await withSupplierNames(api,{records:[]});
  assert.deepEqual(calls,['2,4,99']);
});
