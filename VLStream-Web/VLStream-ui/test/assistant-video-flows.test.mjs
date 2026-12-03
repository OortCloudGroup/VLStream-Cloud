import test from 'node:test'
import assert from 'node:assert/strict'
import { createAssistantVideoFlows } from '../src/utils/assistantVideoFlows.mjs'

const source = {protocol:'VLSTREAM',rowId:'321',state:'ONLINE'}
function fixture() {
    const device = { id:'camera-east',deviceId:'SN-17',deviceName:'东门',sources:[{...source}] }
    const records = [{id:'src-9',stream_id:'',source:{name:'主码流'},manual_enabled:0,state:'IDLE'}]
    const writes = []
    const api = {catalog:async()=>({devices:[device]}),recording:{
        sources:async()=>records,choices:async()=>[{streamId:null,supported:true,name:'主码流'}],runtime:async()=>({ready:true}),
        bind:async args=>{writes.push(['bind',args]);return {id:records[0].id}},
        manual:async(id,enabled)=>{writes.push(['manual',id,enabled]);records[0].manual_enabled=Number(enabled)},
        segments:async (id,date)=>{assert.equal(id,'src-9');assert.equal(date,'2026-11-30');return [{id:'clip',size_bytes:2048}]},
    }}
    const handle=createAssistantVideoFlows(async()=>api)
    const ask=async(question,options={},resume=true)=>(await handle({question,conversationId:'cid',resume},
        {current:()=>true,allowed:()=>true,...options}))?.data?.answer
    return {ask,device,writes,api,records}
}

test('recording commands resolve WVP row and stream, wait for consent and distinguish request from receiving frames', async () => {
    const {ask,writes}=fixture()
    assert.match(await ask('开始手动录像'), /请选择设备/)
    assert.match(await ask('第1台'), /VLSTREAM:321/)
    assert.equal(writes.length,0)
    assert.match(await ask('确认执行'), /已启用手动录像。当前接收状态：未录制/)
    assert.deepEqual(writes,[['bind',{protocol:'VLSTREAM',deviceRowId:'321',streamId:null}],['manual','src-9',true]])
    assert.equal(await ask('确认执行'),undefined)
    assert.match(await ask('停止「东门」手动录像'),/将停止/)
    assert.match(await ask('确认执行'),/已停止手动录像/)
    assert.deepEqual(writes.at(-1), ['manual','src-9',false])
})

test('an unavailable recording receiver does not leave behind a new channel binding',async()=>{
    const {ask,api,records,writes}=fixture()
    records.length=0
    api.recording.runtime=async()=>({ready:false,message:'接收器尚未就绪'})
    assert.match(await ask('开始「东门」手动录像'), /请回复/)
    assert.match(await ask('确认执行'), /接收器尚未就绪/)
    assert.deepEqual(writes,[])
})

test('distinguishes a missing protected video file from an index size mismatch',async()=>{
    const {ask,api}=fixture()
    api.recording.segments=async()=>[{id:'clip',start_ms:20000,size_bytes:2048}]
    api.recording.file=async()=>new Blob([JSON.stringify({code:404})],{type:'application/json'})
    await assert.rejects(ask('验证「东门」录像片段'),/存储中的片段文件暂不可用/)
})

test('plays the selected archived clip on the authorized source and waits for moving frames',async()=>{
    const {ask,api}=fixture()
    let route
    api.recording.segments=async()=>[{id:'one',start_ms:20000},{id:'two',start_ms:30000}]
    api.previewFrame=async(id,current,kind)=>{
        assert.equal(id,'two'); assert.equal(kind,'clip'); assert.equal(current(),true)
        return {width:640,height:360}
    }
    const context={navigate:async target=>{route=target}}
    assert.match(await ask('播放「东门」2026-11-30录像片段',context),/请选择要播放/)
    assert.match(await ask('第2项',context),/正在回放，分辨率 640×360/)
    assert.equal(route.path,'/video-playback'); assert.equal(route.query.day,'2026-11-30')
    assert.equal(route.query.sourceId,'src-9'); assert.equal(route.query.clip,'two')
})

test('an offline camera, revoked access, a missing displayed device or an unrelated confirmation cannot start recording',async()=>{
    const {ask,writes,device}=fixture()
    device.sources[0].state='OFFLINE'
    assert.match(await ask('开始「东门」手动录像'),/离线/)
    device.sources[0].state='ONLINE'
    await ask('开始「东门」手动录像')
    assert.equal(await ask('确认执行',{},false),undefined)
    await ask('开始「东门」手动录像')
    assert.match(await ask('确认执行',{allowed:()=>false}),/权限/)
    await ask('开始「东门」手动录像')
    device.id='replacement'
    await assert.rejects(ask('确认执行'),/已变化/)
    assert.equal(writes.length,0)
})

test('queries packaged segments on the stated date, and submits only a freshly matched OTA candidate', async()=>{
    const {ask,api,writes}=fixture()
    assert.match(await ask('查看「东门」2026-11-30录像片段'), /1 个已封装片段/)
    const candidate={firmwareId:'42',fileName:'east.bin',latestVersion:'2.1'}
    const detail={device:{id:'321',deviceId:'SN-17',cameraModel:'Q',firmwareVersion:'1'},canUpgrade:true,availableUpgrades:[candidate]}
    api.detail=async()=>({data:detail})
    api.upgrade=async(rowId,id)=>{
        writes.push([rowId,id])
        detail.latestTask={requestId:'job',targetVersion:'2.2',deployStatus:'PUBLISHED'}
        return {data:{requestId:'job'}}
    }
    assert.match(await ask('升级「东门」固件'),/设备将在升级期间重启/)
    candidate.latestVersion='2.2'
    assert.match(await ask('确认执行'), /2.2[^]*请回复/)
    assert.equal(writes.length,0)
    assert.match(await ask('确认执行'),/job，当前状态 PUBLISHED/)
    assert.deepEqual(writes,[['321','42']])
})

test('a sharing approval binds the requesting tenant, device and duration; changed targets must be confirmed again',async()=>{
    const {ask,api,writes}=fixture()
    const row={requestId:'9',requesterTenantId:'tenant-b',requesterUserId:'reader',status:'PENDING'}
    api.detail=async()=>({data:{device:{id:'321',visibility:'PRIVATE'}}})
    api.sharing={requests:async()=>({data:[row]}),approve:async(id,days)=>{
        writes.push([id,days]);return {data:{requestId:id,status:'APPROVED',expiresInDays:days}}
    }}
    assert.match(await ask('批准「东门」共享申请'),/授权查看多少天/)
    assert.match(await ask('3天'),/tenant-b[^]*3 天/)
    row.requesterTenantId='tenant-c'
    assert.match(await ask('确认执行'),/tenant-c[^]*请回复/)
    assert.equal(writes.length,0)
    assert.match(await ask('确认执行'),/APPROVED/)
    assert.deepEqual(writes,[['9',3]])
})

test('guides recurring Beijing time windows and verifies the saved plan on the same source', async()=>{
    const {ask,api,records,writes}=fixture()
    api.recording.plan=async(id,plan)=>{ writes.push([id,plan]);records[0].plan=plan }
    assert.match(await ask('设置「东门」录像计划'),/星期和起止时间/)
    assert.match(await ask('周一、周三 22:00 到 06:00'),/跨午夜/)
    assert.equal(writes.length,0)
    assert.match(await ask('确认执行'),/录像配置已保存/)
    assert.deepEqual(writes.at(-1),['src-9',{enabled:true,weekDays:[1,3],startTime:'22:00',endTime:'06:00'}])
})
