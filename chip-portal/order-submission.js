// getRandomValues is available on the VM's HTTP origin as well as HTTPS.
function newSubmissionId() {
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), byte => byte.toString(16).padStart(2, '0')).join('');
}

// Keep a stable identity until the server acknowledges this exact application.
export function orderSubmission(api, makeId = newSubmissionId,
  storage = () => globalThis.sessionStorage,
  confirmChange = () => window.confirm('上一笔申请尚未收到确认。请先核对订单列表。是否将修改后的内容作为另一笔申请提交？')) {
  const attempts = new Map();
  const active = new Map();

  function pending(key) {
    if (!attempts.has(key)) {
      let saved;
      try { saved = JSON.parse(storage().getItem(key)); } catch { /* Storage may be disabled. */ }
      attempts.set(key, Array.isArray(saved) ? saved.filter(item =>
        typeof item?.draft === 'string' && typeof item.key === 'string' && typeof item.orderNumber === 'string') : []);
    }
    return attempts.get(key);
  }

  function save(key, items) {
    try {
      if (items.length) storage().setItem(key, JSON.stringify(items));
      else storage().removeItem(key);
    } catch {
      throw new Error('无法保存或更新重试记录，请允许会话存储并核对订单列表。');
    }
    attempts.set(key, items);
  }

  async function send(key, attempt) {
    const {orderNumber} = attempt;
    let result;
    try {
      result = await api('/orders/create', {
        method: 'POST', headers: {'Idempotency-Key': attempt.key},
        body: JSON.stringify({...JSON.parse(attempt.draft), orderNumber}),
      });
    } catch (error) {
      // Business code 600 also covers an order still being processed.
      if (error?.status === 200 && [400, 602, 603, 604, 605].includes(error.code)) {
        save(key, pending(key).filter(item => item !== attempt));
      }
      throw error;
    }
    if (!/^[1-9][0-9]*$/.test(String(result?.id)) || result.orderNumber !== orderNumber) {
      throw new Error('未收到对应订单的确认，请保持内容不变后重试。');
    }
    save(key, pending(key).filter(item => item !== attempt));
    return result;
  }

  async function submit(accountId, draft) {
    if (accountId === undefined || accountId === null) throw new Error('请重新登录后下单。');
    const key = 'chipsupply_pending_orders:' + accountId;
    const payload = JSON.stringify(draft);
    const busy = active.get(key);
    if (busy) {
      if (busy.payload !== payload) throw new Error('正在提交采购申请，请稍后再试。');
      return busy.promise;
    }
    const items = pending(key);
    let attempt = items.find(item => item.draft === payload);
    if (!attempt) {
      if (items.length && !confirmChange()) throw new Error('已取消提交，请先核对上一笔订单。');
      const id = makeId();
      attempt = {draft: payload, key: 'portal-order:' + id, orderNumber: 'CL-' + Date.now() + '-' + id};
      save(key, [...items, attempt]);
    }
    const promise = send(key, attempt).finally(() => active.delete(key));
    active.set(key, {payload, promise});
    return promise;
  }
  return {submit};
}

export function selectOrderPart(parts, id) {
  if (id == null) return parts[0] ?? null;
  return parts.find(part => String(part.id) === String(id)) ?? null;
}

// Targeted replenishment never needs the catalog. Manual selection reads one page at a time.
export async function orderPartPage(api, {id, name = '', current = 1} = {}) {
  if (id != null) {
    let part;
    try { part = await api('/parts/get/' + encodeURIComponent(id)); }
    catch (error) {
      if (error.status !== 404 && error.code !== 602) throw error;
    }
    const selected = part && selectOrderPart([part], id);
    return {records: selected ? [selected] : [], current: 1, pages: 1};
  }
  return api('/parts/page?' + new URLSearchParams({current, size: 20, name: name.trim()}));
}

export function inventoryPage(api, state, size = 10) {
  return api('/inventory/page?' + new URLSearchParams({
    current: state.page, size, partName: state.search ?? '', warningOnly: Boolean(state.warningOnly),
  }));
}

export function overviewWarnings(api) {
  return inventoryPage(api, {page:1, warningOnly:true}, 4);
}
