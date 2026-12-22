import test from 'node:test';
import assert from 'node:assert/strict';
import {linkedOrder, openLinkedOrder} from './order-route.js';

test('login resumes the same order without truncating long ids or opening a default one', async () => {
  const hash = '#orders?orderId=9007199254740993';
  const seen = [];
  let loggedIn = false;
  const open = () => openLinkedOrder(linkedOrder(hash), () => loggedIn, id => seen.push(id), assert.fail);
  await open();
  assert.deepEqual(seen, []);
  loggedIn = true;
  await open();
  assert.deepEqual(seen, ['9007199254740993']);
  assert.equal(linkedOrder('#orders'), null);
});

test('invalid links never fetch an order and errors are only shown on the current page', async () => {
  const messages = [];
  const notify = message => messages.push(message);
  const target = linkedOrder('#orders?orderId=7');
  await openLinkedOrder(linkedOrder('#orders?orderId=7&orderId=2'), () => true, assert.fail, notify);
  for (const failure of [{status:403}, {code:602}]) {
    await openLinkedOrder(target, () => true, async () => { throw failure; }, notify);
  }
  let current = true;
  await openLinkedOrder(target, () => current, async () => { current = false; throw new Error(); }, notify);
  assert.equal(messages.length, 3);
  assert.equal(new Set(messages).size, 3);
});
