import test from 'node:test';
import assert from 'node:assert/strict';
import {orderSubmission, selectOrderPart} from './order-submission.js';

const draft = {orderDetail: [{partId: 12, quantity: 10}]};
const changed = {orderDetail: [{partId: 12, quantity: 20}]};
const store = () => {
  const map = new Map();
  return {getItem: k => map.get(k), setItem: (k, v) => map.set(k, v), removeItem: k => map.delete(k)};
};

test('a lost acknowledgement survives reload and reuses the same order and key', async () => {
  const storage = store(), calls = [];
  const api = async (_, request) => {
    calls.push(request);
    if (calls.length === 1) throw new Error('timeout');
    return {id: calls.length, orderNumber: JSON.parse(request.body).orderNumber};
  };
  const fresh = () => orderSubmission(api, undefined, () => storage, () => false);
  await assert.rejects(fresh().submit(1, draft), /timeout/);
  await assert.rejects(fresh().submit(1, changed));
  await fresh().submit(2, draft);
  await fresh().submit(1, draft);
  await fresh().submit(1, draft);
  assert.equal(calls.length, 4);
  assert.ok(calls[0].headers['Idempotency-Key']);
  assert.deepEqual(calls[2], calls[0]);
  for (const i of [1, 3]) assert.notEqual(calls[0].headers['Idempotency-Key'], calls[i].headers['Idempotency-Key']);
});

test('overlapping submissions share one request and edited content never sends the old order', async () => {
  const calls = [], local = store();
  const orders = orderSubmission(async (_, req) => {
    calls.push(req);
    if (calls.length === 1) return {};
    return {id: 2, orderNumber: JSON.parse(req.body).orderNumber};
  }, undefined, () => local, () => true);
  await Promise.all([assert.rejects(orders.submit(1, draft)), assert.rejects(orders.submit(1, draft))]);
  await orders.submit(1, changed);
  await orders.submit(1, draft);
  assert.equal(calls.length, 3);
  assert.deepEqual(JSON.parse(calls[1].body).orderDetail, changed.orderDetail);
  assert.notEqual(calls[1].headers['Idempotency-Key'], calls[0].headers['Idempotency-Key']);
  assert.deepEqual(calls[2], calls[0]);
});

test('an unavailable replenishment item never falls back to a different part', () => {
  const parts = [{id: 10}, {id: 20}];
  assert.equal(selectOrderPart(parts, '999'), null);
  assert.equal(selectOrderPart(parts, ''), null);
  assert.equal(selectOrderPart([], 20), null);
  assert.equal(selectOrderPart(parts, '20'), parts[1]);
  assert.equal(selectOrderPart(parts), parts[0]);
});

test('a processing response keeps the attempt, even after a timeout and another retry', async () => {
  const calls = [], local = store();
  const orders = orderSubmission(async (_, req) => {
    calls.push(req);
    if (calls.length === 1) throw new Error('timeout');
    if (calls.length === 2) throw Object.assign(new Error('processing'), {status:200, code:600});
    return {id: '1234', orderNumber: JSON.parse(req.body).orderNumber};
  }, undefined, () => local);
  await assert.rejects(orders.submit(1, draft), /timeout/);
  await assert.rejects(orders.submit(1, draft), /processing/);
  await orders.submit(1, draft);
  assert.deepEqual(calls, [calls[0], calls[0], calls[0]]);
});

test('do not send a new purchase when its recovery identity cannot be saved', async () => {
  let sent = false;
  const orders = orderSubmission(async () => { sent = true; }, undefined, () => { throw new Error('disabled'); });
  await assert.rejects(orders.submit(1, draft));
  assert.equal(sent, false);
});
