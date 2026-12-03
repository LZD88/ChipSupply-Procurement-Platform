const storagePrefix = 'chipsupply_pending_receipt:';

export function receiptDraft(lines, fields) {
  const receiver = String(fields.get('receiver') || '').trim();
  const location = String(fields.get('location') || '').trim();
  if (!receiver || !location) throw new Error('请填写收货人和仓储位置。');

  const received = [];
  for (const line of lines) {
    const value = fields.get('received-' + line.orderDetailId);
    if (value === null || value === '') continue;
    const quantity = Number(value);
    if (!Number.isSafeInteger(quantity) || quantity < 0 || quantity > line.remainingQuantity) {
      throw new Error('本次收货数量必须为整数，且不能超过待收数量。');
    }
    if (quantity > 0) received.push({orderDetailId: line.orderDetailId, quantity});
  }
  if (!received.length) throw new Error('请为至少一项物料填写本次到货数量。');
  return {receiver, location, lines: received};
}

export function receiptBatchPath(orderId) {
  return '/control-tower/reconciliation/' + encodeURIComponent(orderId) + '/receipt-batches';
}

export function receiptBatchSubmission(api, makeNumber = () => 'GR-' + crypto.randomUUID(),
  getStorage = () => globalThis.sessionStorage) {
  const pending = new Map();
  const sending = new Map();
  const keyFor = (accountId, orderId) => storagePrefix + accountId + ':' + orderId;

  function read(key) {
    if (!pending.has(key)) {
      let attempt = null;
      try {
        const saved = JSON.parse(getStorage().getItem(key));
        if (saved?.receiptNumber && saved.receiver && saved.location && saved.lines?.length) attempt = saved;
      } catch { /* In-memory state is available if browser storage is blocked. */ }
      pending.set(key, attempt);
    }
    return pending.get(key);
  }

  function write(key, attempt) {
    pending.set(key, attempt);
    try {
      if (attempt) getStorage().setItem(key, JSON.stringify(attempt));
      else getStorage().removeItem(key);
    } catch { /* Keep the original attempt in the current page. */ }
  }

  async function send(key, orderId, attempt) {
    const result = await api(receiptBatchPath(orderId), {
      method: 'POST',
      body: JSON.stringify(attempt),
    });
    if (result?.receiptNumber !== attempt.receiptNumber) {
      throw new Error('未收到与本批收货单对应的确认结果。');
    }
    write(key, null);
    return result;
  }

  function submit(accountId, orderId, draft) {
    const key = keyFor(accountId, orderId);
    if (sending.has(key)) return sending.get(key);
    let attempt = read(key);
    if (!attempt) {
      if (!draft) throw new Error('原收货批次已确认，请刷新收货记录。');
      attempt = {receiptNumber: makeNumber(), ...draft};
      write(key, attempt);
    }
    const result = send(key, orderId, attempt).finally(() => sending.delete(key));
    sending.set(key, result);
    return result;
  }

  return {
    pending: (accountId, orderId) => read(keyFor(accountId, orderId)),
    clearRejected: (accountId, orderId) => write(keyFor(accountId, orderId), null),
    submit,
  };
}
