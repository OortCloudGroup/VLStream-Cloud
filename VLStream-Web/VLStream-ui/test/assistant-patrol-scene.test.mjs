import test from 'node:test'
import assert from 'node:assert/strict'
import {createPatrolScene,startsPatrolScene} from '../src/utils/assistantPatrolScene.mjs'
import {createNativeRouter} from '../src/utils/assistantNativeRouter.mjs'

function setup(){
    const e={allowed:true,binds:[],saves:[],bad:false,uncertain:false}
    const model='2100141881244565505'
    const api={nodes:async()=>[{id:-173,name:'公司 GPU',enabled:true}],models:async()=>[{modelId:model,name:'模型',version:1,available:true}],
        devices:async()=>({total:1,records:[{id:25,name:'入口'}]}),streams:async()=>[{name:'主码流',supported:true,streamId:null,type:'RTSP'}],
        bind:async c=>{e.binds.push(c);return {...c,deviceRowId:e.bad?'99':c.deviceRowId,grantId:'g'}},
        save:async(type,id,c)=>{e.saves.push(c);if(e.uncertain)throw Error('timeout');return {id:'scene'}},
        get:async()=>({id:'scene',name:'验收',enabled:1,config:{...e.saves[0],cameras:[{grantId:'g'}]}})}
    const dispatch=createNativeRouter([{id:'patrol-scene',starts:startsPatrolScene,run:createPatrolScene(async()=>api)}])
    let last
    e.ask=async(q,c='one')=>{const r=await dispatch({question:q,conversationId:c},last,{current:()=>true,identityCurrent:()=>true,allowed:()=>e.allowed});last=r?.data;return last?.answer}
    e.prepare=async()=>{for(const q of ['新建巡检场景','验收','第一个','1','ONVIF','1','1'])await e.ask(q)}
    return e
}
test('authorized scene wizard binds only after approval, preserves long model IDs and verifies selected settings',async()=>{
    const e=setup();await e.prepare()
    assert.match(await e.ask('告警间隔0秒'),/核对参数/)
    for(const q of ['采样频率3帧','置信度设为80%','录像时长前0秒后20秒','告警间隔45秒'])await e.ask(q)
    assert.equal(e.binds.length,0);assert.equal(e.saves.length,0)
    assert.match(await e.ask('确认创建'),/已创建并启用场景/)
    assert.deepEqual(e.binds,[{protocol:'ONVIF',deviceRowId:'25',streamId:null}])
    assert.deepEqual(e.saves[0],{name:'验收',nodeId:'-173',enabled:true,preSeconds:0,postSeconds:20,sampleFps:3,cameras:['g'],models:[{modelId:'2100141881244565505',confidence:0.8,reportInterval:45,classes:[]}]})
    await e.ask('确认创建');assert.equal(e.saves.length,1)
})
test('scene permission, conversation, grant mismatch and uncertain submission never authorize duplicate writes',async()=>{
    const a=setup();await a.prepare();a.allowed=false;await assert.rejects(a.ask('确认创建'),/权限/);assert.equal(a.binds.length,0)
    const b=setup();await b.prepare();await b.ask('确认创建','other');assert.equal(b.binds.length,0)
    const c=setup();await c.prepare();c.bad=true;assert.match(await c.ask('确认创建'),/不一致/);assert.equal(c.saves.length,0)
    const d=setup();await d.prepare();d.uncertain=true;assert.match(await d.ask('确认创建'),/不要重复创建/);await d.ask('确认创建');assert.equal(d.saves.length,1)
})
