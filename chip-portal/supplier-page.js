export function supplierPage(api, current, name = '', size = 20) {
  return api('/suppliers/page?' + new URLSearchParams({current, size, name: name.trim()}));
}

export async function withSupplierNames(api, page) {
  const valid = id => /^[1-9]\d{0,18}$/.test(id) && BigInt(id) <= 9223372036854775807n;
  const ids = [...new Set(page.records.map(x => String(x.supplierId)).filter(valid))];
  const rows = ids.length ? await api('/suppliers/names?' + new URLSearchParams({ids:ids.join(',')})) : [];
  const names = new Map(rows.map(s => [String(s.id), s.name]));
  return {...page, records: page.records.map(item => ({...item,
    supplierName: item.supplierId === null || item.supplierId === undefined ? '未指定供应商' : names.get(String(item.supplierId)) || '供应商已失效'
  }))};
}

export function bindSupplierPicker(form, api) {
  const input = form.querySelector('#supplier-search'), select = form.elements.supplierId;
  const prev = form.querySelector('#supplier-prev'), next = form.querySelector('#supplier-next');
  const label = form.querySelector('#supplier-status');
  let timer, sequence = 0;
  function load(page, delay = 0) {
    clearTimeout(timer);
    const turn = ++sequence;
    const active = () => turn === sequence && form.isConnected && form.closest('dialog')?.open;
    prev.disabled = next.disabled = true;
    select.replaceChildren(new Option('正在查找…', ''));
    label.textContent = '正在读取';
    timer = setTimeout(async () => {
      if (!active()) return;
      try {
        const result = await supplierPage(api, page, input.value);
        if (!active()) return;
        const rows = result.records;
        select.replaceChildren(new Option(rows.length ? '请选择供应商' : '没有匹配的供应商', ''),
          ...rows.map(row => new Option(row.name+' · '+row.supplierCode, String(row.id))));
        prev.disabled = page <= 1;
        next.disabled = page >= result.pages;
        prev.onclick = () => load(page-1);
        next.onclick = () => load(page+1);
        next.textContent = '下一页';
        label.textContent = '第 '+page+' / '+Math.max(1,result.pages)+' 页';
      } catch {
        if (!active()) return;
        select.replaceChildren(new Option('查询失败', ''));
        label.textContent = '暂时无法加载';
        next.disabled = false;
        next.textContent = '重试';
        next.onclick = () => load(page);
      }
    }, delay);
  }
  input.oninput = () => load(1, 250);
  input.onkeydown = event => {
    if (event.key !== 'Enter' || event.isComposing) return;
    event.preventDefault();
    load(1);
  };
  load(1);
}
