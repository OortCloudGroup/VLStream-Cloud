import test from 'node:test'
import assert from 'node:assert/strict'
import { createNativeRouter } from '../src/utils/assistantNativeRouter.mjs'
import { createAssistantVideoFlows, openVerifiedIpc, requestsVideoLookup, startsVideoFlow, continuesVideoSelection, previewAdvanced, videoFlowPath } from '../src/utils/assistantVideoFlows.mjs'

const source = {protocol:'VLSTREAM',rowId:'321',state:'ONLINE'}

test('an arbitrary live video uses an online previewable camera and reports missing frames honestly', async()=>{
    const {api,ask,device}=fixture()
    api.catalog=async()=>({devices:[device,{...device,id:'no-source',status:'ONLINE',sources:[]},{...device,id:'ready',status:'ONLINE'}]})
    api.canPreview=s=>s.state==='ONLINE'
    api.previewFrame=async()=>null
    let opened
    const question='打开一个视频，哪台都行'
    assert.equal(requestsVideoLookup(question),true)
    assert.match(await ask(question,{navigate:async r=>{opened=r.query.assistantPreview}}),/尚未核实连续出画/)
    assert.equal(opened,'ready')
    api.catalog=async()=>({devices:[device]})
    assert.match(await ask(question,{navigate:()=>assert.fail()}),/没有在线且支持实时预览/)
})

test('archive pages preserve displayed ordinals through reorder and do not turn a missing ordinal into a device ID',async()=>{
    const {ask,api,device}=fixture()
    device.deviceId='2'
    const originals=Array.from({length:21},(_,i)=>({id:'clip'+i,start_ms:1000*i,end_ms:1000*(i+1)}))
    let clips=originals, route
    api.recording.segments=async()=>clips
    api.previewFrame=async()=>({width:10,height:10})
    assert.match(await ask('帮我查一下昨天有没有录像'),/请选择设备/)
    assert.match(await ask('选第二台'),/请选择设备/)
    assert.match(await ask('选第一台'),/1 \/ 2 页/)
    clips=[...originals].reverse()
    assert.match(await ask('下一页'),/2 \/ 2 页[^]*1\. .*clip20/)
    assert.match(await ask('播放第一段',{navigate:async r=>{route=r.query}}),/clip20 正在回放/)
    assert.equal(route.clip,'clip20')
})

test('timed playback opens only a clip covering the Beijing timestamp and never fills a recording gap',async()=>{
    const {ask,api}=fixture()
    const day='2026-11-30', start=+new Date(day+'T18:00:00+08:00')
    const clips=[{id:'one',start_ms:start,end_ms:start+10000},{id:'two',start_ms:start+10000,end_ms:start+20000}]
    api.recording.segments=async(id,date)=>{assert.equal(date,day);return clips}
    let target,calls=0
    api.previewFrame=async id=>{assert.equal(id,'two');return {width:100,height:50}}
    const ctx={navigate:async r=>{calls++;target=r.query}}
    assert.match(await ask('回放东门2026-11-30 18:00:10 的录像',ctx),/片段 two 正在回放/)
    assert.equal(target.at,String(start+10000))
    assert.match(await ask('回放东门2026-11-30 18:00:20 的录像',ctx),/没有覆盖该时刻/)
    assert.match(await ask('看看东门2026-11-30 18:00:10 有没有录像',ctx),/1 个已封装片段/)
    assert.match(await ask('回放东门2026-11-30 28:00 的录像',ctx),/有效的北京时间/)
    assert.equal(calls,1)
})

test('spoken archive lookup and playback follow the displayed device, day, recording source and clip',async()=>{
    const {api,records}=fixture()
    const clips=[{id:'A',start_ms:1000,end_ms:2000},{id:'B',start_ms:3000,end_ms:4000}]
    let rows=clips,route,last
    const days=[]
    api.recording.segments=async(id,day)=>{days.push(day);return rows}
    api.previewFrame=async()=>({width:320,height:240})
    const native=createNativeRouter([{id:'video',starts:startsVideoFlow,continues:continuesVideoSelection,run:createAssistantVideoFlows(async()=>api)}])
    const ask=async(question,conversationId='one')=>{
        last=(await native({question,conversationId},last,{allowed:p=>p==='/video-playback',current:()=>true,navigate:async t=>{route=t}}))?.data
        return last?.answer
    }
    assert.match(await ask('我想看看东门2026-11-30都录了哪些片段'),/2 个已封装片段[^]*1\. .*A[^]*2\. .*B/)
    rows=[...clips].reverse()
    assert.match(await ask('打开刚才的第二段录像'),/片段 B 正在回放/)
    assert.equal(route.query.clip,'B')
    assert.deepEqual(days,['2026-11-30','2026-11-30'])
    assert.match(await ask('查一下2026-11-30有没有录像'),/请选择设备/)
    await ask('东门')
    rows=[clips[0]]
    assert.match(await ask('播放第一段'),/已变化或已不可见/)
    await ask('看看「东门」2026-11-30有没有录像')
    records[0].id='new-channel'
    assert.match(await ask('播放第一段'),/已变化或已不可见/)
    await ask('看看东门昨天有哪些录像')
    assert.match(await ask('播放第一段','other'),/请先列出/)
    assert.equal(route.query.clip,'B')
})

test('closing a live preview is bound to its opening request, identity and conversation', async()=>{
    const {api}=fixture()
    api.previewFrame=async()=>({width:640,height:480})
    const handle=createAssistantVideoFlows(async()=>api)
    let currentIdentity=true
    const closes=[]
    const ctx={allowed:()=>true,current:()=>true,identityCurrent:()=>currentIdentity,navigate:async()=>{},
        closePreview:async({id,request})=>{closes.push([id,request]);return true}}
    const ask=async(question,conversationId='a',requestId='open1')=>(await handle({question,conversationId,requestId},ctx))?.data.answer
    await ask('打开东门的实时画面')
    assert.match(await ask('关闭刚才的实时预览','b'),/没有可关闭/)
    assert.match(await ask('关闭刚才的实时预览'),/已关闭「东门」/)
    assert.match(await ask('关闭刚才的实时预览'),/没有可关闭/)
    await ask('打开东门的实时画面')
    currentIdentity=false
    assert.match(await ask('关闭刚才的预览'),/没有可关闭/)
    assert.deepEqual(closes,[['camera-east','open1']])
    assert.equal(startsVideoFlow('关闭「西门」的预览'),false)
})

test('a stalled frame counter cannot be masked by the media clock',()=>{
    assert.equal(videoFlowPath('列出可预览设备'),'/video-square')
    assert.equal(videoFlowPath('查看录像片段'),'/video-playback')
    assert.equal(previewAdvanced({frames:5,time:1},{frames:5,time:2}),false)
    assert.equal(previewAdvanced({frames:5,time:2},{frames:6,time:2}),true)
    assert.equal(previewAdvanced({frames:null,time:1},{frames:null,time:2}),true)
})

test('live preview follows the displayed authorized list across reorder and rejects a disappeared row',async()=>{
    const devices=['南门','东门'].map((name,i)=>({id:'row'+i,deviceName:name,status:'ONLINE',sources:[source]}))
    let visible=[...devices],last, target
    const api={catalog:async()=>({devices:visible}),canPreview:()=>true,previewFrame:async()=>null}
    const run=createNativeRouter([{id:'video',starts:startsVideoFlow,continues:continuesVideoSelection,run:createAssistantVideoFlows(async()=>api)}])
    const ask=async (question,id)=>{last=(await run({question,requestId:id,conversationId:'a'},last,
        {current:()=>true,allowed:()=>true,navigate:async to=>{target=to.query}}))?.data;return last?.answer}
    visible.push({id:'no-source', deviceName:'无播放来源',status:'ONLINE',sources:[]})
    const listed=await ask('列出可预览的摄像头','a')
    assert.match(listed,/2\. 东门/)
    assert.doesNotMatch(listed,/无播放来源/)
    visible.reverse()
    assert.match(await ask('帮我打开第二台的实时画面','b'),/东门.*尚未核实/)
    assert.deepEqual(target,{assistantPreview:'row1',assistantPreviewRequest:'b'})
    await ask('列出可预览设备','natural-list')
    assert.match(await ask('播放刚才列表里第 2 台摄像头的实时画面','natural-select'),/南门.*尚未核实/)
    await ask('列出可预览设备','c')
    visible=[devices[0]]
    assert.match(await ask('预览第一台','d'),/已不在/)
    assert.equal(target.assistantPreviewRequest,'natural-select')
    assert.match(await ask('看看南门的实时视频','e'),/南门.*尚未核实/)
    assert.equal(target.assistantPreviewRequest,'e')
})
function fixture() {
    const device = { id:'camera-east',deviceId:'SN-17',deviceName:'东门',sources:[{...source}] }
    const records = [{id:'src-9',stream_id:'',source:{name:'主码流'},manual_enabled:0,state:'IDLE'}]
    const writes = []
    const api = {getReviewOptions:async()=>({code:200,data:[
        {id:'321',systemProvider:true,visionProvider:false,available:true,modelName:'glm-test'},
        {id:'-1',systemProvider:true,visionProvider:true,available:true,modelName:'qwen-test'}
    ]}),catalog:async()=>({devices:[device]}),recording:{
        sources:async()=>records,choices:async()=>[{streamId:null,supported:true,name:'主码流'}],runtime:async()=>({ready:true}),
        bind:async args=>{writes.push(['bind',args]);return {id:records[0].id}},
        manual:async(id,enabled)=>{writes.push(['manual',id,enabled]);records[0].manual_enabled=Number(enabled)},
        segments:async (id,date)=>{assert.equal(id,'src-9');assert.equal(date,'2026-11-30');return [{id:'clip',size_bytes:2048}]},
    }}
    const handle=createAssistantVideoFlows(async()=>api)
    const ask=async(question,options={},resume=true)=>(await handle({question,conversationId:'cid',resume,visionProvider:options.visionProvider},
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
        writes.push([id,days]);return {data:{requestId:id,grantId:'18',status:'APPROVED',expiresInDays:days}}
    },grants:async()=>({data:{rows:[{grantId:'18',requesterTenantId:'tenant-c',status:'ACTIVE',expiresAt:'2026-12-04 09:00:00'}],total:1}})}
    assert.match(await ask('批准「东门」共享申请'),/授权查看多少天/)
    assert.match(await ask('3天'),/tenant-b[^]*3 天/)
    row.requesterTenantId='tenant-c'
    assert.match(await ask('确认执行'),/tenant-c[^]*请回复/)
    assert.equal(writes.length,0)
    assert.match(await ask('确认执行'),/已批准.*查看授权有效至 2026-12-04 09:00:00/)
    assert.deepEqual(writes,[['9',3]])
})

test('approval by spoken ordinal keeps the displayed applicant after a queue reorder',async()=>{
    const {ask,api,writes}=fixture()
    const rows=['甲','乙'].map((tenant,i)=>({requestId:String(912801+i),requesterTenantId:tenant,requesterUserId:'申请人',status:'PENDING'}))
    api.detail=async()=>({data:{device:{id:'321',visibility:'PRIVATE'}}})
    api.sharing={requests:async()=>({data:rows}),approve:async(id,days)=>{
        writes.push([id,days]);return {data:{requestId:id,status:'APPROVED'}}
    }}
    const list=await ask('批准「东门」共享申请')
    assert.match(list,/2\. 租户 乙/);assert.doesNotMatch(list,/91280|PENDING/)
    rows.reverse()
    assert.match(await ask('批准第二条'),/向租户 乙/)
    assert.match(await ask('3天'),/租户 乙/)
    assert.deepEqual(writes,[])
    await ask('确认执行')
    assert.deepEqual(writes,[['912802',3]])
})

test('later approval pages keep their displayed identities and do not select a singleton on navigation',async()=>{
    const {ask,api,writes}=fixture()
    const rows=Array.from({length:21},(_,i)=>({requestId:String(500+i),requesterTenantId:'组织'+(i+1),requesterUserId:'申请人',status:'PENDING'}))
    api.detail=async()=>({data:{device:{id:'321',visibility:'PRIVATE'}}})
    api.sharing={requests:async()=>({data:rows}),approve:async(id)=>{writes.push(id);return {data:{requestId:id,status:'APPROVED'}}}}
    assert.match(await ask('批准「东门」共享申请'),/第 1\/2 页/)
    rows.reverse()
    assert.match(await ask('下一页'),/第 2\/2 页[^]*1\. 租户 组织21/)
    assert.match(await ask('上一页'),/第 1\/2 页[^]*1\. 租户 组织1 ·/)
    await ask('下一页')
    assert.match(await ask('第二条'),/请选择/)
    assert.match(await ask('批准第一条'),/向租户 组织21/)
    await ask('5天');assert.deepEqual(writes,[])
    await ask('确认执行');assert.deepEqual(writes,['520'])
})

test('read-only queue checks permission on every page and discards vanished entries',async()=>{
    const {ask,api,writes}=fixture()
    const rows=Array.from({length:21},(_,i)=>({requestId:String(500+i),requesterTenantId:'组织'+(i+1),requesterUserId:'申请人',status:'PENDING'}))
    let allowed=true,reads=0
    api.sharePermissions=async()=>allowed?['vlstream:device:share:approve']:[]
    api.detail=async()=>({data:{device:{id:'321',visibility:'PRIVATE'}}})
    api.sharing={requests:async()=>{reads++;return {data:rows}}}
    assert.match(await ask('查看「东门」待审批共享申请'),/第 1\/2 页/)
    allowed=false
    assert.match(await ask('下一页'),/没有设备共享审批权限/)
    assert.equal(reads,1)
    allowed=true
    await ask('查看「东门」待审批共享申请')
    rows.pop()
    assert.match(await ask('下一页'),/记录已变化/)
    assert.deepEqual(writes,[])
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

test('approval with an unreadable or mismatched grant never asserts a verified expiry',async()=>{
    for(const records of [null,[{grantId:'17',requesterTenantId:'other',status:'ACTIVE',expiresAt:'2026-12-09'}]]){
        const {ask,api,writes}=fixture()
        api.detail=async()=>({data:{device:{id:'321',visibility:'PRIVATE'}}})
        api.sharing={requests:async()=>({data:[{requestId:'7',status:'PENDING',requesterTenantId:'reader',requesterUserId:'2'}]}),
            approve:async(id,days)=>{writes.push(id);return {data:{requestId:id,grantId:'17',status:'APPROVED',expiresInDays:days}}},
            grants:async()=>{if(!records)throw Error('offline');return {data:{rows:records,total:1}}}}
        await ask('批准「东门」共享申请');await ask('7天')
        const answer=await ask('确认执行')
        assert.match(answer,/尚未核实授权记录/);assert.doesNotMatch(answer,/有效至/)
        assert.deepEqual(writes,['7'])
    }
})

test('revocation reads the exact grant on the owner device and preserves the public access warning',async()=>{
    const {ask,api,writes}=fixture()
    api.detail=async()=>({data:{device:{id:'321',visibility:'PUBLIC'}}})
    let revoked=false
    const calls=[]
    api.sharing={grants:async(id,{pageNum,status})=>{
        calls.push([id,status,pageNum])
        const selected={grantId:'901',requesterTenantId:'tenant-b',requesterUserId:'77',
            canRevoke:!revoked,status:revoked?'REVOKED':'ACTIVE'}
        if(status==='ACTIVE')return {data:{rows:[selected],total:1}}
        const others=Array.from({length:100},(_,i)=>({grantId:String(i+1),status:'EXPIRED'}))
        return {data:{rows:pageNum===1?others:[selected],total:101}}
    },revoke:async id=>{writes.push(id);revoked=true;return {data:{grantId:id,status:'REVOKED'}}}}
    assert.match(await ask('撤销「东门」共享授权'),/公开权限/)
    assert.deepEqual(writes,[])
    assert.match(await ask('确认执行'),/查看授权已撤销。设备仍可通过公开权限查看/)
    assert.deepEqual(writes,['901'])
    assert.deepEqual(calls.slice(-2),[['321','ALL',1],['321','ALL',2]])
})

test('a directory selection uses the displayed page ref after reorder and verifies fresh access before applying',async()=>{
    const {ask,api,writes}=fixture()
    const pages=[]
    const devices=Array.from({length:23},(_,i)=>({deviceRef:(i+1).toString(16).padStart(32,'0'),
        deviceName:'共享摄像头'+(i+1),visibility:'PRIVATE',viewerAccess:'NONE'}))
    api.sharing={directory:async({pageNum,pageSize})=>{
        pages.push(pageNum);return {data:{total:devices.length,rows:devices.slice((pageNum-1)*pageSize,pageNum*pageSize)}}
    },access:async ref=>({data:devices.find(d=>d.deviceRef===ref)}),
    apply:async(ref,reason)=>{writes.push([ref,reason]);return {data:{deviceRef:ref,status:'PENDING',requestId:'31'}}}}
    assert.match(await ask('列出共享设备'),/第 1\/2 页/)
    assert.match(await ask('上一页'),/第一页/)
    assert.match(await ask('下一页'),/1\. 共享摄像头21/)
    assert.match(await ask('下一页'),/最后一页/)
    assert.match(await ask('第4台'),/本页列出的/)
    assert.match(await ask('第2台'),/共享摄像头22/)
    const ref=devices[21].deviceRef
    devices.reverse()
    assert.match(await ask('申请查看第二台'),/共享摄像头22.*理由/)
    assert.match(await ask('核对现场'),/确认执行/)
    assert.equal(writes.length,0)
    assert.match(await ask('确认执行'),/共享申请正在等待审批/)
    assert.deepEqual(writes,[[ref,'核对现场']])
    assert.deepEqual(pages,[1,2])
})
test('an access change between selection and confirmation prevents a redundant sharing request',async()=>{
    const {ask,api,writes}=fixture()
    const device={deviceRef:'f'.repeat(32),deviceName:'东门',visibility:'PRIVATE',viewerAccess:'NONE'}
    api.sharing={directory:async()=>({data:{total:1,rows:[device]}}),access:async()=>({data:device}),apply:async()=>writes.push('sent')}
    assert.match(await ask('申请查看「东门」共享设备'),/理由/)
    await ask('不填写');device.viewerAccess='GRANTED'
    assert.match(await ask('确认执行'),/已授权查看/)
    assert.deepEqual(writes,[])
})

test('a shared preview follows the displayed ordinal and returns only an authorized ref to the read-only player',async()=>{
    const device={deviceRef:'a'.repeat(32),deviceName:'南门',visibility:'PRIVATE',viewerAccess:'GRANTED'}
    const api={sharing:{directory:async()=>({data:{rows:[device],total:1}}),access:async ref=>{
        assert.equal(ref,device.deviceRef)
        return {data:{...device,streamUrl:'must-not-leave-wvp'}}
    }},catalog:async()=>assert.fail('shared previews must not use owner catalog')}
    const route=createNativeRouter([{id:'video',starts:startsVideoFlow,run:createAssistantVideoFlows(async()=>api)}])
    let last
    async function ask(question){last=(await route({question,conversationId:'share-preview'},last,{allowed:p=>p==='/video-square',current:()=>true}))?.data;return last}
    await ask('查看共享目录')
    const preview=await ask('预览第一台')
    assert.equal(preview.sharedPreviewRef,device.deviceRef)
    assert.doesNotMatch(JSON.stringify(preview),/must-not-leave-wvp|正在播放/)
    assert.equal((await ask('预览共享设备「南门」')).sharedPreviewRef,device.deviceRef)
    await ask('查看共享目录')
    device.viewerAccess='NONE'
    const denied=await ask('播放第1台')
    assert.equal(denied.sharedPreviewRef,undefined)
    assert.match(denied.answer,/未授权/)
})

test('device review uses the verified business id and caller identity; only a confirmed change is written and read back',async()=>{
    const {ask,api,writes}=fixture()
    const identity={tenant:'test'}, ctx={identity}
    let reads=0
    api.detail=async id=>({data:{device:{id,deviceId:'SN-17'}}})
    const initial={enabled:false,mode:'OFF',revision:'7',algorithms:[],promptTemplate:'侧门'}
    api.reviewScopeSettings=async(type,id,user,change)=>{
        assert.deepEqual([type,id,user],['DEVICE','SN-17',identity])
        if (change) {
            writes.push(change)
            if (change.enabled) Object.assign(initial,change,{revision:'8'})
            return {code:200,data:change.enabled}
        }
        reads++
        return {code:200,data:{...initial}}
    }
    assert.match(await ask('查询设备自动复核状态',ctx),/请选择设备/)
    assert.match(await ask('第一台',ctx),/SN-17[^]*关闭/)
    assert.match(await ask('帮我看看设备「东门」的自动复核开着吗？',ctx),/SN-17[^]*关闭/)
    assert.match(await ask('开启设备「东门」的自动复核',ctx),/费用[^]*确认执行/)
    assert.match(await ask('取消',ctx),/取消/)
    assert.deepEqual(writes,[])
    await ask('开启设备「SN-17」的自动复核',ctx)
    const before=reads
    assert.match(await ask('确认执行',ctx),/已开启/)
    assert.equal(reads,before+2)
    assert.deepEqual(writes,[{enabled:true,mode:'ALL',providerId:'321',revision:'7',promptTemplate:'侧门',algorithms:[]}])
    assert.equal(await ask('确认执行',ctx),undefined)
    await ask('关闭设备「东门」的自动复核',ctx)
    await assert.rejects(()=>ask('确认执行',ctx),/无法核实执行结果/)
})

test('device review refuses missing permission, ambiguous write questions and mismatched device details',async()=>{
    const {ask,api}=fixture()
    api.detail=async id=>({data:{device:{id,deviceId:'other'}}})
    assert.equal(startsVideoFlow('开启设备自动复核？'),false)
    assert.match(await ask('开启设备「东门」的自动复核',{allowed:p=>p!=='/llm-review-tasks'}),/没有大模型复核权限/)
    assert.match(await ask('开启设备「东门」的自动复核'),/业务编号无法对应/)
})

test('device review follow-up stays with the just displayed account, conversation, source and business id',async()=>{
    const {api,device}=fixture()
    let alive=true,writes=0,last
    api.detail=async id=>({data:{device:{id,deviceId:device.deviceId}}})
    const rule={enabled:false,revision:0,algorithms:[]}
    api.reviewScopeSettings=async(type,id,user,change)=>{
        if (!change) return {code:200,data:{...rule}}
        writes++;assert.equal(id,'SN-17')
        Object.assign(rule,change,{revision:rule.revision+1})
        return {code:200,data:rule.enabled}
    }
    const router=createNativeRouter([{id:'video',starts:startsVideoFlow,continues:continuesVideoSelection,run:createAssistantVideoFlows(async()=>api)}])
    const ask=async(question,conversationId='one')=>(last=(await router({question,conversationId},last,
        {allowed:()=>true,current:()=>true,identityCurrent:()=>alive}))?.data)?.answer
    const read='查询设备「SN-17」的自动复核状态'
    await ask(read)
    assert.match(await ask('那把它打开'),/SN-17[^]*费用/)
    assert.equal(writes,0)
    assert.match(await ask('确认执行'),/已开启/)
    assert.match(await ask('再看看它的状态'),/已开启/)
    assert.match(await ask('它现在开着吗？'),/已开启/)
    assert.match(await ask('关闭它'),/确认执行/)
    assert.match(await ask('取消'),/取消/)
    await ask(read)
    assert.equal(await ask('把它关掉','other'),undefined)
    await ask(read)
    alive=false
    assert.match(await ask('把它关闭'),/身份已变化/)
    alive=true
    await ask(read)
    device.deviceId='replacement'
    assert.match(await ask('把它关掉'),/已变化/)
    assert.equal(writes,1)
})

test('opening the vendor console requires a ready endpoint and rechecks its identity before issuing one session',async()=>{
    const {api,ask,device}=fixture()
    const d={id:'321',deviceId:device.deviceId,online:true}
    const st={deviceId:d.deviceId,endpointId:'ep',configGeneration:4,featureEnabled:true,configured:true,desiredState:'ENABLED',agentOnline:false,routeStatus:'APPLIED',tunnelStatus:'ONLINE',localWebStatus:'AVAILABLE'}
    api.detail=async()=>({data:{device:d}})
    api.ipcStatus=async()=>({data:st})
    assert.match(await ask('打开设备「东门」的原厂后台'),/代理未连接/)
    st.agentOnline=true
    assert.match(await ask('打开设备「东门」的原厂后台'),/确认打开「东门」/)
    const target={id:d.deviceId,rowId:d.id,endpoint:'ep',generation:4},urls=[]
    let calls=0
    const ops={detail:api.detail,status:api.ipcStatus,open:async()=>{calls++;return {data:{accessUrl:'https://ipc.example.test/session'}}}}
    const popup={location:{replace:u=>urls.push(u)}}
    st.configGeneration++
    await assert.rejects(openVerifiedIpc(target,ops,()=>true,popup),/已变化/)
    assert.equal(calls,0)
    st.configGeneration=4
    await openVerifiedIpc(target,ops,()=>true,popup)
    assert.equal(calls,1)
    assert.deepEqual(urls,['https://ipc.example.test/session'])
    let current=true
    ops.open=async()=>{current=false;return {data:{accessUrl:'https://ipc.example.test/changed'}}}
    await assert.rejects(openVerifiedIpc(target,ops,()=>current,popup),/已变化/)
    assert.equal(urls.length,1)
})

test('IPC directory separates unavailable checks and binds ready choices across catalog reorder without issuing a session',async()=>{
    const {ask,api,device}=fixture()
    const choices=['一号门','二号门','三号门','四号门'].map((name,i)=>({...device,id:'cam'+i,deviceId:'serial'+i,deviceName:name,status:i===3?'OFFLINE':'ONLINE',sources:[{protocol:'VLSTREAM',rowId:String(i+1)}]}))
    api.catalog=async()=>({devices:choices.slice()})
    api.detail=async id=>({data:{device:{id,deviceId:'serial'+(Number(id)-1),online:true}}})
    api.ipcStatus=async id=>{
        if (id==='serial1')throw Error('unavailable')
        if (id==='serial3')assert.fail('offline row should not request endpoint status')
        return {data:{deviceId:id,configured:id!=='serial2',featureEnabled:true,desiredState:'ENABLED',agentOnline:true,routeStatus:'APPLIED',tunnelStatus:'ONLINE',localWebStatus:'AVAILABLE',endpointId:'e',configGeneration:1}}
    }
    const answer=await ask('哪些摄像机能打开原厂后台？')
    assert.match(answer,/已检查 4 台.*有 1 台/)
    assert.match(answer,/1\. 一号门/)
    for(const reason of ['尚未激活','读取未成功','目录显示离线'])assert.match(answer,new RegExp(reason))
    choices.reverse()
    assert.match(await ask('第一台'),/确认打开「一号门」/)
})

test('IPC readiness pages keep original membership and stop on a change of identity',async()=>{
    const {api,ask,device}=fixture()
    let current=true
    let data=Array.from({length:21},(_,i)=>({...device,id:'cam-'+i,deviceId:'ipc-'+i,status:'OFFLINE'}))
    api.catalog=async()=>({devices:data})
    assert.match(await ask('哪些设备能访问原厂页面？',{identityCurrent:()=>current}),/第 1 \/ 2 页，已检查 20 台/)
    data=data.slice(0,20).reverse()
    assert.match(await ask('下一页'),/第 2 \/ 2 页，已检查 1 台[^]*目录已变化：1 台/)
    current=false
    assert.match(await ask('上一页'),/身份已变化/)
})

test('sharing approval queue checks exact WVP permission before listing owned devices',async()=>{
    const {ask,api}=fixture()
    let reads=0
    const catalog=api.catalog
    api.catalog=async(...args)=>{reads++;return catalog(...args)}
    api.sharePermissions=async()=>['*:*:*']
    assert.match(await ask('查看待审批共享申请'),/没有设备共享审批权限/)
    api.sharePermissions=async()=>null
    assert.match(await ask('查看待审批共享申请'),/未能核对/)
    assert.equal(reads,0)
    api.sharePermissions=async()=>['vlstream:device:share:approve']
    assert.match(await ask('查看待审批共享申请'),/请选择设备/)
    assert.equal(reads,1)
})

test('my sharing requests display the device name and business status without internal IDs',async()=>{
    const {ask,api}=fixture()
    api.sharing={mine:async()=>({data:[{requestId:'internal42',deviceName:'门口',status:'PENDING'}]})}
    assert.equal(await ask('查看我的共享申请'),'我的共享申请共 1 条。\n1. 门口 · 待审批')
})

test('recognized archive questions reach the original video flow without turning into recording changes',()=>{
    for(const phrase of ['看看「192.168.70.12」2026-12-02有没有录像','回放东门2026-11-30 18:00:10 的录像','播放刚才的第一段录像'])
        assert.equal(requestsVideoLookup(phrase),true)
    for(const phrase of ['停止平台录像','设置录像保留时间','你能干什么','查询告警']) assert.equal(requestsVideoLookup(phrase),false)
})

test('a shared application follow-up rechecks live access without starting a player or trusting stale approval',async()=>{
    const {sharedApplicationAccess}=await import('../src/utils/assistantShareDecisions.mjs')
    const refs=['a'.repeat(32),'b'.repeat(32)]
    const reads=[]
    let access='PENDING'
    const read=async ref=>{reads.push(ref);return {data:{deviceRef:ref,deviceName:'东门',visibility:'PRIVATE',viewerAccess:access}}}
    const ask=(n,current=()=>true)=>sharedApplicationAccess(refs,n,read,current)
    assert.match((await ask(2)).data.answer,/待审批.*暂时不能/)
    access='GRANTED'
    assert.match((await ask(2)).data.answer,/已授权查看.*可以/)
    assert.match((await ask(3)).data.answer,/无法定位/)
    let checks=0
    await assert.rejects(ask(1,()=>++checks===1),/权限已变化/)
    assert.deepEqual(reads,[refs[1],refs[1],refs[0]])
})

test('a device review requested with built-in vision requires confirmation for this model', async()=>{
    const {ask,api,writes}=fixture()
    const identity={tenant:'test'}, ctx={identity,visionProvider:true}
    const rule={enabled:false,revision:0,algorithms:[]}
    api.detail=async id=>({data:{device:{id,deviceId:'SN-17'}}})
    api.reviewScopeSettings=async(type,id,user,change)=>{
        if (!change) return {code:200,data:{...rule}}
        writes.push(change)
        Object.assign(rule,change,{revision:1})
        return {code:200,data:rule.enabled}
    }
    assert.match(await ask('开启设备「东门」的自动复核',ctx),/qwen-test[^]*免费[^]*确认执行/)
    assert.equal(writes.length,0)
    assert.match(await ask('确认执行',ctx),/已开启/)
    assert.deepEqual(writes,[{enabled:true,mode:'ALL',revision:0,providerId:'-1',promptTemplate:'',algorithms:[]}])
})

test('device review requires a new confirmation after the LLM model name changes',async()=>{
    const {ask,api,writes}=fixture()
    api.detail=async id=>({data:{device:{id,deviceId:'SN-17'}}})
    api.reviewScopeSettings=async(type,id,user,change)=>{
        if (change) writes.push(change)
        return {code:200,data:{enabled:false,revision:0,algorithms:[]}}
    }
    assert.match(await ask('开启设备「东门」的自动复核'),/glm-test[^]*费用/)
    api.getReviewOptions=async()=>({code:200,data:[{id:'321',systemProvider:true,available:true,modelName:'new-model'}]})
    assert.match(await ask('确认执行'),/new-model[^]*确认执行/)
    api.getReviewOptions=async()=>({code:200,data:[]})
    await assert.rejects(ask('确认执行'),/不可用/)
    assert.deepEqual(writes,[])
})

test('selective review is preserved on read, explicit off is versioned, and enabling discloses overrides',async()=>{
    const {ask,api,writes}=fixture()
    const rule={mode:'SELECTED',revision:2,enabled:true,algorithms:[{modelId:'helmet',selected:true,providerId:'321'}]}
    api.detail=async id=>({data:{device:{id,deviceId:'SN-17'}}})
    api.reviewScopeSettings=async(type,id,user,change)=>{
        if (!change) return {code:200,data:{...rule}}
        writes.push(change)
        Object.assign(rule,change,{revision:rule.revision+1})
        return {code:200,data:rule.enabled}
    }
    assert.match(await ask('查询设备「SN-17」的自动复核状态'),/仅复核所选的 1 个算法/)
    assert.match(await ask('关闭设备「东门」的自动复核'),/跳过算法和分类复核/)
    rule.revision++
    assert.match(await ask('确认执行'),/确认执行/)
    assert.equal(writes.length,0)
    assert.match(await ask('确认执行'),/已关闭/)
    assert.deepEqual(writes,[{mode:'OFF',enabled:false,revision:3}])
    const ctx={visionProvider:true}
    assert.match(await ask('开启设备「东门」的自动复核',ctx),/免费[^]*单独设置[^]*glm-test[^]*费用/)
    assert.match(await ask('确认执行',ctx),/已开启/)
    assert.equal(writes[1].algorithms[0].providerId,'321')
})
