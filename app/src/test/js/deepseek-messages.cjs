'use strict';
const assert = require('node:assert/strict');
// Offline, Node 24. Supply the installed DSH adapter's lib/index.js as argv[2].
// Optional argv[3] is a known R2 preload for reproducing the original failure.
// No provider, shell, Android credentials, or real tools are used.
const path = require('node:path');
if (!process.argv[2]) throw new Error('Expected path to dsh-llm-deepseek/lib/index.js');
const {DeepSeekAdapter,resolveAdapterOptions}=require(path.resolve(process.argv[2]));
const tag='<｜｜DSML｜｜', leak=tag+'tool_calls> '+tag+'invoke name="bash"> '+tag+'parameter name="command" string="true">SAMPLE_ONLY</｜｜DSML｜｜parameter></｜｜DSML｜｜invoke></｜｜DSML｜｜tool_calls>';
const events=blocks=>[{type:'message_start',message:{usage:{input_tokens:12}}},
  ...blocks.flatMap(([content_block,...deltas],index)=>[{type:'content_block_start',index,content_block},...deltas.map(delta=>({type:'content_block_delta',index,delta})),{type:'content_block_stop',index}]),
  {type:'message_delta',delta:{stop_reason:blocks.some(b=>b[0].type==='tool_use')?'tool_use':'end_turn'},usage:{output_tokens:42}},
  {type:'message_stop'}];
const text=(...parts)=>[{type:'text',text:''},...parts.map(text=>({type:'text_delta',text}))];
const tool=[{type:'tool_use',id:'t1',name:'bash',input:{}},{type:'input_json_delta',partial_json:'{"command":"SAMPLE_ONLY"}'}];
let reply,requests=[];
globalThis.fetch=async (url,init)=>{
  requests.push({url,body:JSON.parse(init.body)});
  return reply();
};
const baseline=!!process.argv[3];
require(baseline?path.resolve(process.argv[3]):'../../main/assets/su-preload.cjs');
const user={role:'user',content:[{type:'text',text:'Check time'}]};
const tools=[{name:'bash',description:'fixture only',parameters:{type:'object',properties:{command:{type:'string'}}}}];
async function run(blocks,{baseURL, messages=[user],useTools=true, eol='\r\n',fragment=false,raw}={}){
  let config=resolveAdapterOptions({baseURL});
  const adapter=new DeepSeekAdapter({options:()=>config,resolveAuth:async()=>({headers:{}}),resolveUserId:()=>'fixture',prepareExtensions:async()=>({fields:{},accept:async()=>{}})});
  const body=Buffer.from(events(blocks).map(e=>': ping'+eol+'event: '+e.type+eol+'data: '+JSON.stringify(e)+eol+eol).join(''));
  reply=raw||(()=>new Response(new ReadableStream({start(c){
    if(fragment)for(let b of body)c.enqueue(Uint8Array.of(b));else c.enqueue(body);c.close();
  }}),{headers:{'Content-Type':'text/event-stream; charset=utf-8'}}));
  const out=[];
  const before=requests.length;
  for await(const c of adapter.stream({provider:'deepseek',model:config.models[0].id,messages,...(useTools?{tools}:{})}))out.push(c);
  assert.equal(requests.length-before,1);
  const deltas=out.filter(c=>c.type==='text-delta').map(c=>c.text).join('');
  const settled=out.filter(c=>c.type==='block-end').map(c=>c.block);
  assert.equal(settled.filter(b=>b.type==='text').map(b=>b.text).join(''),deltas);
  assert.equal(out.at(-1).type,'finish');
  assert.equal(out.at(-2).usage.outputTokens,42);
  return {deltas,settled,reason:out.at(-1).reason.kind,request:requests.at(-1)};
}
(async()=>{
 const a=await run([text(...leak)],{fragment:true});
 console.log('DSH',a.request.url,'text contains DSML:',a.deltas.includes('DSML'),'block types:',a.settled.map(b=>b.type),'finish:',a.reason);
 const b=await run([tool]);
 console.log('structured:',b.settled.map(b=>b.type),b.reason);
 assert.equal(b.settled[0].type,'tool-call');
 if(baseline){assert.equal(a.deltas,leak);return;}
 assert(!a.deltas.includes('DSML')&&a.deltas.includes('未执行'));
  assert.equal(a.settled.length,1);
 assert.equal(a.reason,'stop');
 assert.equal(b.settled[0].arguments,'{"command":"SAMPLE_ONLY"}');
 assert.equal(b.reason,'tool-calls');
 for(const sample of [leak,leak.replaceAll('｜｜','｜'),leak.replaceAll('｜','|'),leak.replaceAll('｜｜','|')]){
   for(const eol of ['\n','\r\n','\r']){
    const x=await run([[{type:'text',text:'  '+sample.slice(0,5)},...text(...sample.slice(5)).slice(1)]],{eol});
    assert.equal(x.deltas,a.deltas);
    assert.equal((await run([[{type:'text',text:sample+'后续正常文字'}]],{eol})).deltas,a.deltas+'后续正常文字');
   }
 }
 for(const sample of ['你好🌏', '<', '<|DSML', '  ', '  \n<｜｜DSML｜｜tool_calls>', '示例：'+leak, '~~~\n'+leak+'\n~~~','<｜｜DSML｜｜tool_calls> 解释', '用法：' + tag, 'a'.repeat(100000)]){
   const x=await run([text(...(sample.length<512?[...sample]:[sample]))]);
   assert.equal(x.deltas,sample);
 }
 const mixed=await run([[{type:'thinking',thinking:leak}],text('你好'),tool,text(leak)]);
 assert.deepEqual(mixed.settled.map(b=>b.type),['reasoning','text','tool-call','text']);
 assert.equal(mixed.settled[0].text,leak);
 assert.equal(mixed.deltas,'你好'+a.deltas);
 assert.equal((await run([text(leak)],{useTools:false})).deltas,leak);
 for(const baseURL of ['https://proxy.invalid/anthropic','https://api.deepseek.com.example.org/anthropic','https://api.deepseek.com/other']){
   assert.equal((await run([text(leak)],{baseURL})).deltas,leak);
 }
 const assistant=text=>({role:'assistant',source:{kind:'model'},content:[{type:'text',text}]});
 const query=text=>({role:'user',content:[{type:'text',text}]});
 for(const past of [leak,a.deltas]){
   const messages=[user,assistant(past),query('继续')];
   const copy=JSON.stringify(messages);
   const x=await run([tool],{messages});
   assert.equal(x.reason,'tool-calls');
   assert.equal(JSON.stringify(messages),copy);
   assert(!JSON.stringify(x.request.body).includes(past));
   assert(x.request.body.messages[1].content[0].text.includes('did not run'));
   const y=await run([text('ok')],{messages,baseURL:'https://proxy.invalid/v1'});
   assert.equal(y.request.body.messages[1].content[0].text,past);
 }
 const discuss=await run([text(leak)],{messages:[user,assistant(leak),query('解释 DSML')]});
 assert.equal(discuss.deltas,leak);
 assert.equal(discuss.request.body.messages[1].content[0].text,leak);
 const bad=()=>new Response('event: message_start\ndata: {bad}\n\n',{headers:{'Content-Type':'text/event-stream'}});
 await assert.rejects(()=>run([],{raw:bad}),/invalid JSON/);
 const short=()=>new Response('event: message_start\ndata: {"type":"message_start","message":{"usage":{}}}\n\n',{headers:{'Content-Type':'text/event-stream'}});
 await assert.rejects(()=>run([],{raw:short}),/before message_stop/);
 const fail=()=>new Response('{"error":{"message":"fixture rejection"}}',{status:403,headers:{'Content-Type':'application/json'}});
 await assert.rejects(()=>run([],{raw:fail}),/fixture rejection/);
 // Cancel while a prefix is incomplete, with no implicit retry.
 const cancel = new AbortController();
 let cancelled = false;
 reply = () => new Response(new ReadableStream({
   start(c) {
     cancel.signal.addEventListener('abort',()=>{if(!cancelled)c.close()});
     c.enqueue(Buffer.from(': heartbeat\n'));
     c.enqueue(Buffer.from('event: content_block_start\ndata: {"index":0,"type":"content_block_start","content_block":{"type":"text","text":"<"}}\n\n'));
   },
   cancel() { cancelled = true; }
 }), {headers:{'content-type':'text/event-stream'}});
 const init = {method:'POST',body:JSON.stringify(a.request.body),headers:{'x-deepseek-harness-user-id':'test'},signal:cancel.signal};
 const stream = (await fetch(a.request.url,init)).body.getReader();
 const heartbeat = await stream.read();
 assert.equal(Buffer.from(heartbeat.value).toString(),': heartbeat\n');
 const done = stream.cancel();
 if (process.env.TDSH_SU_BARE === '1') cancel.abort();
 await done;
 await new Promise(r=>setImmediate(r));
 if (process.env.TDSH_SU_BARE !== '1') assert(cancelled);
 // The bare runtime tees a second stream for the HUD. Close the fixture.
 cancel.abort();
 console.log('PASS: '+requests.length+' mock requests, no API calls');

})().catch(e=>{console.error(e);process.exitCode=1;});
