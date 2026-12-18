const queues = {
  approval: ['待审批', '按下单时间从早到晚排列，打开订单可查看审批操作。'],
  overdue: ['逾期到货', '仅包含超过预计交付日、仍在采购中的订单。'],
  shortage: ['库存缺口', '按安全库存与预警值中的较高值计算现货缺口。补货建议另计在途数量。'],
  discrepancy: ['对账异常', '仅列出三单齐备且数量或金额不符的订单。']
};

// The previous page is supplied only by the current view's pagination buttons.
export async function readInboxPage(api, kind, page, previous) {
  const reuse = previous?.kind === kind && Object.keys(queues).every(key =>
    Number.isFinite(previous.counts?.[key]));
  const params = new URLSearchParams({kind, page, size:20});
  if (reuse) params.set('includeAllCounts', 'false');
  const data = await api('/v2/control-tower/todos?' + params);
  const counts = {...(reuse ? previous.counts : {}), ...data.counts, [kind]:data.total};
  return {...data, counts};
}

export function procurementInbox(data, {escapeHtml: esc, num, money, table, analyticsPagination, issueButton}) {
  const {kind, counts, items} = data;
  const tabs = Object.entries(queues).map(([key, [name]]) =>
    `<button type="button" data-category="${key}" aria-pressed="${kind===key}"><span>${name}</span><strong>${num(counts[key])}</strong></button>`).join('');
  const heads = {
    approval: ['订单编号','下单时间','订单金额','操作'],
    overdue: ['订单编号','预计到货','超出时间','操作'],
    shortage: ['物料','现货 / 预警线','缺口','操作'],
    discrepancy: ['订单编号','发票编号','差异原因','操作']
  };
  const rows = items.map(x => {
    const order = `<button class="text-button" data-order="${esc(x.orderId)}">查看订单 →</button>`;
    if (kind==='shortage') return `<tr><td>${esc(x.partName)}<span class="model">${esc(x.partCode)}</span></td>
      <td>${num(x.currentQuantity)} / ${num(x.safetyStock)}</td><td><strong>${num(x.gap)} 片</strong></td>
      <td><button class="text-button" data-replenishment-detail="${esc(x.partId)}">查看补货建议 →</button></td></tr>`;
    const first = `<td class="mono">${esc(x.orderNumber)}</td>`;
    if (kind==='overdue') return `<tr>${first}<td>${esc(x.expectedDeliveryDate)}</td><td>${num(x.overdueDays)} 天</td>
      <td>${order} ${issueButton('order-anomalies',x.orderId)}</td></tr>`;
    if (kind==='discrepancy') return `<tr>${first}<td>${esc(x.invoiceNumber)}</td><td>${x.differences.map(esc).join('、')}</td>
      <td>${order} ${issueButton('reconciliation',x.orderId)}</td></tr>`;
    return `<tr>${first}<td>${esc(String(x.orderTime || '—').replace('T',' ').slice(0,19))}</td><td>${money(x.totalAmount)}</td><td>${order}</td></tr>`;
  });
  return `<div class="todo-tabs" role="group" aria-label="选择待办类别">${tabs}</div>
    <section class="panel section-gap"><div class="panel-head"><div><h2>${queues[kind][0]}</h2><small>${queues[kind][1]}</small></div>
    <span class="pill">共 ${num(data.total)} 条</span></div>
    ${rows.length ? table(heads[kind],rows) : '<div class="empty">当前页没有待办</div>'}</section>${analyticsPagination(data)}`;
}
