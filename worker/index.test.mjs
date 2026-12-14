import {readFile} from 'node:fs/promises';
import test from 'node:test';
import assert from 'node:assert/strict';
let source=await readFile(new URL('./index.js',import.meta.url),'utf8');
source=source.replace('import { DurableObject } from "cloudflare:workers";',
    'class DurableObject {constructor(ctx,env){this.ctx=ctx;this.env=env;}}');
const {CineOneContainer,default:worker}=await import('data:text/javascript;base64,'+Buffer.from(source).toString('base64'));
const secret='q'.repeat(64);
const uuid=n=>`00000000-0000-4000-8000-${String(n).padStart(12,'0')}`;
function fixture(){
 const db=new Map();let alarm=null;let boots=0;let next=1;
 const storage={get:async k=>structuredClone(db.get(k)),put:async(k,v)=>db.set(k,structuredClone(v)),
  getAlarm:async()=>alarm,setAlarm:async t=>{alarm=t;},
  list:async({prefix})=>new Map([...db].filter(([k])=>k.startsWith(prefix)).map(([k,v])=>[k,structuredClone(v)])),
  delete:async k=>{for(const key of Array.isArray(k)?k:[k])db.delete(key);}};
 const container={running:false,stops:0,async setInactivityTimeout(){},signal(){this.stops++;},async destroy(){this.stops++;}};
 const env={INTERNAL_SYNC_SECRET:secret};
 const ctx={storage,container,blockConcurrencyWhile:fn=>fn()};
 const f={db,storage,container,env,logs:new Map(),keys:new Map(),starts:[],auto:false,blocked:false,lost:false,
  get boots(){return boots;},get alarm(){return alarm;}};
 f.bind=()=>{
  f.object=new CineOneContainer(ctx,env);
  f.object.ensureReady=async()=>{boots++;container.running=true;};
  f.object.api=async(path,body)=>{
   const error=status=>{const e=new Error();e.status=status;throw e;};
   if(path==='plan')return{enabled:f.auto,providerIds:[1,2],providers:[{id:1,name:'A'},{id:2,name:'B'}]};
   if(path.startsWith('logs/')){
    const id=Number(path.split('/')[1]);const log=f.logs.get(id);if(!log)error(404);
    if(path.endsWith('/cancel')){log.cancelRequested=true;}
    return{...log};
   }
   if(path==='start'&&!f.auto)error(409);
   if(f.keys.has(body.requestKey)){
    const id=f.keys.get(body.requestKey);const old=f.logs.get(id);
    if(old.phase==='RETRYABLE'){
      old.phase='RUNNING';old.status='PROCESSING';old.busy=true;
      f.starts.push({path,...body});
    }
    return{id};
   }
   if(f.blocked||[...f.logs.values()].some(l=>l.busy))error(409);
   const id=next++;f.keys.set(body.requestKey,id);
   f.logs.set(id,{id,status:'PROCESSING',phase:'RUNNING',busy:true});f.starts.push({path,...body});
   const res=await f.object.fetch(new Request('https://test/__cineone/watch',{
    method:'POST',headers:{'X-Internal-Sync-Secret':secret},body:JSON.stringify({logId:id,deadlineAt:body.deadlineAt})}));
   assert.equal(res.status,204);
   if(f.lost){f.lost=false;throw new Error('lost response');}
   return{id};
  };
 };
 f.bind();
 f.enqueue=async(providerId,key=uuid(providerId),name=String(providerId))=>{
  const response=await f.object.fetch(new Request('https://test/__cineone/manual-queue',{
   method:'POST',headers:{'X-Internal-Sync-Secret':secret},
   body:JSON.stringify({providerId,providerName:name,requestKey:key})}));
  assert.equal(response.status,202);return response.json();
 };
 f.snapshot=async()=>{
  const res=await f.object.fetch(new Request('https://test/__cineone/manual-queue',{
   headers:{'X-Internal-Sync-Secret':secret}}));return res.json();
 };
 f.tick=async()=>{alarm=null;await f.object.alarm();};
 f.complete=(id,status='SUCCESS',phase='DONE')=>Object.assign(f.logs.get(id),{status,phase,busy:false});
 return f;
}
test('unauthorized enqueue rejected before obtaining DO',async()=>{
 let called=0;const res=await worker.fetch(new Request('https://test/__cineone/manual-queue'),{
  INTERNAL_SYNC_SECRET:secret,CINEONE_CONTAINER:{getByName(){called++;}}});
 assert.equal(res.status,401);assert.equal(called,0);
});
test('enqueue persists and snapshot does not boot backend',async()=>{
 const f=fixture();const result=await f.enqueue(1);assert.ok(result.queueId);
 const snap=await f.snapshot();assert.equal(snap.items[0].status,'QUEUED');
 assert.equal(snap.items[0].position,1);assert.equal(f.boots,0);assert.ok(f.alarm);
});
test('manual queue runs FIFO without browser requests',async()=>{
 const f=fixture();await f.enqueue(1);await f.enqueue(2);await f.enqueue(3);
 await f.tick();assert.deepEqual(f.starts.map(j=>j.providerId),[1]);
 await f.tick();assert.equal(f.starts.length,1);
 f.complete(1);await f.tick();await f.tick();assert.deepEqual(f.starts.map(j=>j.providerId),[1,2]);
 f.complete(2);await f.tick();await f.tick();assert.deepEqual(f.starts.map(j=>j.providerId),[1,2,3]);
 f.complete(3);await f.tick();assert.equal(f.alarm,null);
});
test('same provider is deduplicated for simultaneous submissions',async()=>{
 const f=fixture();const [a,b]=await Promise.all([f.enqueue(1,uuid(11)),f.enqueue(1,uuid(12))]);
 assert.equal(a.queueId,b.queueId);assert.equal((await f.snapshot()).items.length,1);
 await f.tick();f.complete(1);await f.tick();
 const retry=await f.enqueue(1,uuid(12));assert.equal(retry.queueId,a.queueId);
 await f.tick();assert.equal(f.starts.length,1);
});
test('manual sync ignores disabled automatic Settings',async()=>{
 const f=fixture();f.auto=false;await f.enqueue(1);await f.tick();
 assert.equal(f.starts[0].path,'manual-start');
});
test('queue survives DO reconstruction',async()=>{
 const f=fixture();await f.enqueue(1);await f.enqueue(2);await f.tick();f.bind();
 await f.tick();assert.equal(f.starts.length,1);
 f.complete(1);await f.tick();await f.tick();assert.equal(f.starts[1].providerId,2);
});
test('lost start response retries the same SQL request key',async()=>{
 const f=fixture();await f.enqueue(1);f.lost=true;await f.tick();await f.tick();
 assert.equal(f.starts.length,1);assert.equal((await f.snapshot()).items[0].logId,1);
});
test('waiting time does not consume execution timeout',async()=>{
 const f=fixture();await f.enqueue(1);await f.enqueue(2);await f.tick();
 let state=await f.storage.get('syncQueue');const queued=state.jobs.find(j=>j.providerId===2);
 queued.enqueuedAt=Date.now()-4*3600000;await f.storage.put('syncQueue',state);
 assert.equal(queued.deadlineAt,undefined);f.complete(1);await f.tick();await f.tick();
 assert.ok(f.starts[1].deadlineAt>Date.now()+7100000);
});
test('legacy busy job keeps new job queued, not failed',async()=>{
 const f=fixture();await f.enqueue(1);f.blocked=true;await f.tick();
 assert.equal((await f.snapshot()).items[0].status,'QUEUED');
 f.blocked=false;await f.tick();assert.equal(f.starts.length,1);
});
test('preparation retry does not skip to the next provider',async()=>{
 const f=fixture();await f.enqueue(1);await f.enqueue(2);await f.tick();
 f.complete(1,'FAILED','RETRYABLE');await f.tick();await f.tick();
 assert.deepEqual(f.starts.map(j=>j.providerId),[1,1]);
 assert.equal(f.starts[0].requestKey,f.starts[1].requestKey);
});
test('failed job does not stop following jobs',async()=>{
 const f=fixture();await f.enqueue(1);await f.enqueue(2);await f.tick();
 f.complete(1,'FAILED','INTERRUPTED');await f.tick();await f.tick();assert.equal(f.starts[1].providerId,2);
});
test('timeout cancels only the sync, not the backend',async()=>{
 const f=fixture();await f.enqueue(1);await f.tick();
 const w=await f.storage.get('watch:1');w.deadlineAt=Date.now()-1;await f.storage.put('watch:1',w);
 await f.tick();assert.equal(f.logs.get(1).cancelRequested,true);assert.equal(f.container.stops,0);
});
test('Cron enqueues all eligible providers and completes batch',async()=>{
 const f=fixture();f.auto=true;
 await worker.scheduled({scheduledTime:Date.UTC(2026,11,12,19)},
  {CINEONE_CONTAINER:{getByName:()=>f.object}});
 assert.equal((await f.storage.get('autoBatch')).date,'2026-12-13');
 await f.tick();f.complete(1);await f.tick();await f.tick();f.complete(2);await f.tick();
 assert.equal((await f.storage.get('autoBatch')).status,'SUCCEEDED');
});
test('automatic batch shares existing manual job for same provider',async()=>{
 const f=fixture();await f.enqueue(1);f.auto=true;await f.object.scheduleDaily('2026-12-13');
 await f.tick();f.complete(1);await f.tick();await f.tick();f.complete(2);await f.tick();
 assert.deepEqual(f.starts.map(j=>j.providerId),[1,2]);
 assert.equal((await f.storage.get('autoBatch')).status,'SUCCEEDED');
});
test('manual request adopts queued automatic job without duplicate',async()=>{
 const f=fixture();f.auto=true;await f.object.scheduleDaily('2026-12-13');await f.tick();
 const manual=await f.enqueue(2,uuid(22));assert.equal(manual.duplicate,true);f.auto=false;
 f.complete(1);await f.tick();await f.tick();
 assert.equal(f.starts[1].providerId,2);assert.equal(f.starts[1].path,'manual-start');
});
