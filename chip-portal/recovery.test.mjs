import test from 'node:test';
import assert from 'node:assert/strict';
import {recoveryUI} from './recovery.js';
const escapeHtml=value=>String(value??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const setup=(role,api)=>recoveryUI({api,escapeHtml,num:String,hasRole:(...roles)=>roles.includes(role),modal(){},refresh(){}});
test('agent never fetches or displays privileged recovery controls',async()=>{
  let requests=0;const ui=setup('agent',async()=>{requests++;});
  assert.equal(ui.issueButton('reconciliation',1),'');assert.equal(await ui.issuePanel('reconciliation'),'');assert.equal(await ui.outboxPanel(),'');assert.equal(requests,0);
});
test('issue lists escape user annotations and auditors receive only read controls',async()=>{
  const ui=setup('auditor',async()=>({total:1,items:[{kind:'reconciliation',orderId:1,orderNumber:'PO-1',assignee:'<script>',deadline:'2026-12-10',state:'IN_PROGRESS',note:'<img onerror=bad>'}]}));
  const html=await ui.issuePanel('reconciliation');assert.match(html,/处理中/);assert.match(html,/&lt;img/);assert.doesNotMatch(html,/<img/);assert.match(html,/data-issue-order="1"/);
});
test('manual replay appears only for an admin and DEAD event with the current revision',async()=>{
  const data={maxAttempts:8,items:[{id:4,eventId:'EVT-4',eventType:'CREATED',status:'DEAD',attempts:8,revision:19}]};
  const admin=await setup('admin',async()=>data).outboxPanel(),auditor=await setup('auditor',async()=>data).outboxPanel();
  assert.match(admin,/data-outbox-revision="19"/);assert.doesNotMatch(auditor,/data-outbox-retry/);
});
test('outbox status filtering and paging reach later events without replaying them',async()=>{
  const requests=[];let refreshes=0;
  const ui=recoveryUI({api:async url=>{requests.push(url);const query=new URL(url,'https://fixture.local').searchParams;return {maxAttempts:8,page:Number(query.get('page')),size:Number(query.get('size')),total:126,hasMore:query.get('page')==='1',counts:[{status:'PENDING',total:125},{status:'DEAD',total:1}],items:query.get('page')==='2'?[{id:126,eventId:'LATE-DEAD',eventType:'CREATED',status:'DEAD',attempts:8,revision:17}]:[]};},escapeHtml,num:String,hasRole:(...roles)=>roles.includes('admin'),modal(){},refresh(){refreshes++;}});
  let html=await ui.outboxPanel();assert.match(requests[0],/page=1&size=20/);assert.match(html,/筛选共 126 条/);assert.match(html,/全部状态计数/);assert.match(html,/data-outbox-page="2"/);
  const controls={};const pages=[{dataset:{outboxPage:'2'},disabled:false}];
  const previousDocument=globalThis.document;
  globalThis.document={querySelector:selector=>({addEventListener:(type,fn)=>{controls[selector]=fn;}}),querySelectorAll:selector=>selector==='[data-outbox-page]'?pages:[]};
  try {
    ui.bind();await controls['#outbox-status']({target:{value:'DEAD'}});await ui.outboxPanel();assert.match(requests.at(-1),/page=1&size=20&status=DEAD/);
    await pages[0].onclick();html=await ui.outboxPanel();assert.match(requests.at(-1),/page=2&size=20&status=DEAD/);assert.match(html,/LATE-DEAD/);assert.match(html,/data-outbox-revision="17"/);
    await controls['#outbox-size']({target:{value:'100'}});await ui.outboxPanel();assert.match(requests.at(-1),/page=1&size=100&status=DEAD/);
    assert.equal(refreshes,3);assert.ok(requests.every(url=>!url.includes('/retry')));
  } finally {globalThis.document=previousDocument;}
});
