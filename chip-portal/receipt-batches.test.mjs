import test from 'node:test';
import assert from 'node:assert/strict';
import {receiptBatchPath, receiptBatchSubmission, receiptDraft} from './receipt-batches.js';

const lines = [
  {orderDetailId: 10, orderedQuantity: 500, receivedQuantity: 200, remainingQuantity: 300},
  {orderDetailId: 11, orderedQuantity: 100, receivedQuantity: 0, remainingQuantity: 100},
];
const fields = values => new URLSearchParams({receiver: '仓管员', location: ' ESD-A ', ...values});

test('收货单仅提交本次增量，拦截超过待收数量或空批次', () => {
  assert.deepEqual(receiptDraft(lines, fields({'received-10': '200', 'received-11': '0'})), {
    receiver: '仓管员', location: 'ESD-A', lines: [{orderDetailId: 10, quantity: 200}],
  });
  for (const value of ['301', '1.4', '-1']) {
    assert.throws(() => receiptDraft(lines, fields({'received-10': value})), /不能超过待收/);
  }
  assert.throws(() => receiptDraft(lines, fields({'received-10': '0'})), /至少一项/);
  assert.throws(() => receiptDraft(lines, fields({receiver: ' ', 'received-10': '20'})), /请填写收货人/);
});

test('响应丢失后刷新仍按同账号、同订单复用原批次号和明细', async () => {
  const stored = new Map();
  const getStorage = () => ({
    getItem: key => stored.get(key) ?? null,
    setItem: (key, value) => stored.set(key, value),
    removeItem: key => stored.delete(key),
  });
  const requests = [];
  async function api(path, request) {
    requests.push({path, request});
    if (requests.length === 1) throw new TypeError('network interrupted');
    return {receiptNumber: 'GR-fixture', orderStatus: 3, remainingQuantity: 300, replayed: true};
  }
  const initial = receiptBatchSubmission(api, () => 'GR-fixture', getStorage);
  await assert.rejects(initial.submit(1, 8, receiptDraft(lines, fields({'received-10': '200'}))), /network interrupted/);
  const resumed = receiptBatchSubmission(api, () => assert.fail('retry must reuse receipt number'), getStorage);
  assert.equal(resumed.pending(2, 8), null);
  assert.equal(resumed.pending(1, 9), null);
  assert.equal(resumed.pending(1, 8).receiptNumber, 'GR-fixture');
  assert.equal((await resumed.submit(1, 8)).remainingQuantity, 300);
  assert.deepEqual(requests[1], requests[0]);
  assert.equal(requests[0].path, receiptBatchPath(8));
  assert.equal(requests[0].request.method, 'POST');
  assert.equal(resumed.pending(1, 8), null);
});

test('同批重复点击共用发送结果，响应单号不符时继续保留原批次', async () => {
  let respond, calls = 0;
  const submit = receiptBatchSubmission(() => {
    calls++;
    return new Promise(resolve => { respond = resolve; });
  }, () => 'GR-original', () => { throw new Error('storage unavailable'); });
  const draft = receiptDraft(lines, fields({'received-10': '200'}));
  const first = submit.submit(1, 8, draft);
  assert.equal(submit.submit(1, 8, draft), first);
  assert.equal(calls, 1);
  respond({receiptNumber: 'GR-other'});
  await assert.rejects(first, /未收到与本批收货单对应/);
  assert.equal(submit.pending(1, 8).receiptNumber, 'GR-original');
});
