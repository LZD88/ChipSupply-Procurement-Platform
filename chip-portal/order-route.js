export function linkedOrder(hash) {
  if (!hash.startsWith('#orders?')) return null;
  const ids = new URLSearchParams(hash.slice('#orders?'.length)).getAll('orderId');
  if (ids.length !== 1 || !/^[1-9][0-9]{0,18}$/.test(ids[0]) || BigInt(ids[0]) > 9223372036854775807n) {
    return {error:'订单链接无效，请按订单号查找。'};
  }
  return {id:ids[0]};
}

export async function openLinkedOrder(target, current, details, notify) {
  if (!target || !current()) return;
  if (target.error) return notify(target.error);
  try {
    await details(target.id, current);
  } catch (failure) {
    if (!current() || failure.status === 401) return;
    if (failure.status === 403 || failure.code === 403) return notify('当前账号无权查看这笔订单。');
    if (failure.status === 404 || failure.code === 602) return notify('未找到对应订单，请核对订单编号。');
    notify(failure.message || '订单详情暂时不可用。');
  }
}
