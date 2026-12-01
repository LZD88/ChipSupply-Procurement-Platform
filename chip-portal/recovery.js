// User-facing business issue annotations; original business documents stay authoritative.
export function recoveryUI({api,escapeHtml,num,money,hasRole,modal,refresh}) {
  const states={OPEN:'待处理',IN_PROGRESS:'处理中',READY_FOR_VERIFICATION:'待验证',VERIFIED:'已验证'};
  const eventStates={PENDING:'等待重试',PROCESSING:'投递中',DEAD:'待人工处理',PUBLISHED:'已投递'};
  const outboxQuery={page:1,size:20,status:''};
  const allowed=()=>hasRole('admin','purchase','warehouse','auditor');
  const maintain=()=>hasRole('admin','purchase','warehouse');
  const issueButton=(kind,id)=>allowed()?`<button class="secondary" data-issue-kind="${kind}" data-issue-order="${id}">处理与验证</button>`:'';
  async function issuePanel(kind) {
    if(!allowed())return '';
    const result=await api('/control-tower/issues?'+new URLSearchParams({kind,size:20}));
    return `<section class="panel section-gap"><div class="panel-head"><div><h2>处理进度</h2><small>独立记录责任人与进度；“已验证”表示验证当时业务数据满足条件。</small></div><span class="pill">共 ${num(result.total)} 条 · 最近 20 条</span></div>${result.items.length?`<div class="table-scroll"><table><thead><tr><th>订单</th><th>进度</th><th>负责人 / 截止</th><th>说明</th><th>操作</th></tr></thead><tbody>${result.items.map(item=>`<tr><td>${escapeHtml(item.orderNumber)}</td><td>${states[item.state]||escapeHtml(item.state)}</td><td>${escapeHtml(item.assignee||'未指派')}<span class="model">${escapeHtml(item.deadline||'未设置日期')}</span></td><td>${escapeHtml(item.note)}</td><td>${issueButton(kind,item.orderId)}</td></tr>`).join('')}</tbody></table></div>`:'<p class="empty">从异常或差异条目点击“处理与验证”开始跟进。</p>'}</section>`;
  }
  async function editIssue(kind,id) {
    const detail=await api(`/control-tower/issues/${kind}/${id}`);const writable=maintain();
    modal('问题处理与验证',`<p class="notice">保存处理记录不修改订单、库存或单据。请在业务页面修正后提交待验证，再由系统核验。</p><form id="issue-form"><div class="form-grid section-gap"><label>负责人账号<input name="assignee" maxlength="50" value="${escapeHtml(detail.assignee||'')}" ${writable?'':'disabled'} placeholder="已有启用账号"></label><label>截止日期<input name="deadline" type="date" value="${escapeHtml(detail.deadline||'')}" ${writable?'':'disabled'}></label><label>处理进度<select name="state" ${writable?'':'disabled'}>${['OPEN','IN_PROGRESS','READY_FOR_VERIFICATION'].map(state=>`<option value="${state}" ${detail.state===state?'selected':''}>${states[state]}</option>`).join('')}</select></label><label class="full">处理说明<textarea name="note" rows="3" maxlength="1000" ${writable?'':'disabled'}>${escapeHtml(detail.note||'')}</textarea></label></div><p>当前：${states[detail.state]} · 版本 ${detail.revision}${detail.verifiedAt?' · 验证时间 '+escapeHtml(String(detail.verifiedAt).replace('T',' ')):''}</p><p class="form-error" role="alert"></p><div class="form-actions">${writable?'<button class="primary" type="submit">保存处理记录</button>':''}${writable&&detail.state==='READY_FOR_VERIFICATION'?'<button class="secondary" type="button" id="verify-issue">核验业务数据</button>':''}</div></form><details class="section-gap"><summary>当前业务依据与处理历史</summary><pre class="recovery-evidence">${escapeHtml(JSON.stringify({facts:detail.facts,history:detail.history},null,2))}</pre></details>`);
    const form=document.querySelector('#issue-form');
    async function perform(operation) {
      form.querySelectorAll('button').forEach(button=>button.disabled=true);
      try {await operation();await editIssue(kind,id);await refresh(false);}
      catch(error){form.querySelector('.form-error').textContent=error.message;form.querySelectorAll('button').forEach(button=>button.disabled=false);}
    }
    form.onsubmit=event=>{event.preventDefault();if(!writable)return;const data=Object.fromEntries(new FormData(form));perform(()=>api(`/control-tower/issues/${kind}/${id}`,{method:'PUT',body:JSON.stringify({revision:detail.revision,assignee:data.assignee?.trim()||null,deadline:data.deadline||null,state:data.state,note:data.note||''})}));};
    form.querySelector('#verify-issue')?.addEventListener('click',()=>perform(()=>api(`/control-tower/issues/${kind}/${id}/verify`,{method:'POST',body:JSON.stringify({revision:detail.revision})})));
  }
  async function outboxPanel() {
    if(!hasRole('admin','auditor'))return '';
    const parameters=new URLSearchParams({page:outboxQuery.page,size:outboxQuery.size});
    if(outboxQuery.status)parameters.set('status',outboxQuery.status);
    const data=await api('/control-tower/outbox?'+parameters);
    const page=data.page??outboxQuery.page,size=data.size??outboxQuery.size,total=data.total??data.items.length;
    return `<section class="panel section-gap"><div class="panel-head"><div><h2>事件投递处理</h2><small>自动尝试最多 ${data.maxAttempts} 次；人工重投保留原事件编号，消费者继续幂等。</small></div></div><div class="toolbar recovery-toolbar"><label>事件状态<select id="outbox-status" aria-label="筛选事件状态"><option value="">全部未完成</option>${Object.entries(eventStates).map(([value,label])=>`<option value="${value}" ${outboxQuery.status===value?'selected':''}>${label}</option>`).join('')}</select></label><label>每页<select id="outbox-size" aria-label="每页事件数量">${[20,50,100].map(value=>`<option value="${value}" ${size===value?'selected':''}>${value} 条</option>`).join('')}</select></label><span class="count-label" role="status">筛选共 ${num(total)} 条 · 第 ${num(page)} / ${num(Math.max(1,Math.ceil(total/size)))} 页</span></div><p class="muted recovery-counts">全部状态计数：${(data.counts||[]).map(item=>`${eventStates[item.status]||escapeHtml(item.status)} ${num(item.total)}`).join(' · ')||'暂无事件'}。实时分页，事件状态变化可能影响后续页。</p>${data.items.length?`<div class="table-scroll"><table><thead><tr><th>事件</th><th>状态</th><th>尝试 / 下次时间</th><th>错误类型</th><th>操作</th></tr></thead><tbody>${data.items.map(item=>`<tr><td>${escapeHtml(item.eventId)}<span class="model">${escapeHtml(item.eventType)}</span></td><td>${eventStates[item.status]||escapeHtml(item.status)}</td><td>${item.attempts}<span class="model">${escapeHtml(item.nextAttemptAt||'')}</span></td><td>${escapeHtml(item.errorType||'无')}</td><td>${hasRole('admin')&&item.status==='DEAD'?`<button class="secondary" data-outbox-retry="${item.id}" data-outbox-revision="${item.revision}">重新投递此事件</button>`:'—'}</td></tr>`).join('')}</tbody></table></div>`:'<p class="empty">当前筛选和页码没有事件。可调整状态或返回上一页。</p>'}<div class="pagination recovery-pagination"><button class="secondary" data-outbox-page="${page-1}" ${page<=1?'disabled':''}>上一页</button><span>当前 ${num(data.items.length)} 条 / 筛选共 ${num(total)} 条</span><button class="secondary" data-outbox-page="${page+1}" ${data.hasMore?'':'disabled'}>下一页</button></div></section>`;
  }
  function bind() {
    document.querySelector('#outbox-status')?.addEventListener('change',async event=>{outboxQuery.status=event.target.value;outboxQuery.page=1;await refresh(false);});
    document.querySelector('#outbox-size')?.addEventListener('change',async event=>{outboxQuery.size=Number(event.target.value);outboxQuery.page=1;await refresh(false);});
    document.querySelectorAll('[data-outbox-page]').forEach(button=>button.onclick=async()=>{if(button.disabled)return;outboxQuery.page=Number(button.dataset.outboxPage);await refresh(false);});
    document.querySelectorAll('[data-issue-kind]').forEach(button=>button.onclick=()=>editIssue(button.dataset.issueKind,button.dataset.issueOrder).catch(error=>modal('暂时无法打开',`<p>${escapeHtml(error.message)}</p>`)));
    document.querySelectorAll('[data-outbox-retry]').forEach(button=>button.onclick=async()=>{button.disabled=true;try{await api(`/control-tower/outbox/${button.dataset.outboxRetry}/retry`,{method:'POST',body:JSON.stringify({revision:Number(button.dataset.outboxRevision)})});await refresh();}catch(error){button.textContent=error.message;button.disabled=false;}});
  }
  return {issueButton,issuePanel,outboxPanel,bind};
}
