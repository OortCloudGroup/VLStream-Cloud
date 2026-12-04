import test from 'node:test'
import assert from 'node:assert/strict'
import {previousTurnSummary,readableReply,wantsIdentifiers,withReplyChoices} from '../src/utils/assistantReplyPresentation.mjs'

test('ordinal follow-ups receive the visible event list unless the user requests identifiers', () => {
    const id='AETY-00-89NN-9AO4-00000005'
    const answer='2. 2026-12-04 01:56:50 · 攀高 · 上报设备 '+id
    const turn={question:'列出告警',result:{answer}}
    assert.match(previousTurnSummary(turn,'第二条是什么时间？'),/01:56:50 · 攀高 · 上报设备（尾号 0005）$/)
    assert.ok(previousTurnSummary(turn,'给我完整编号').includes(id))
    assert.equal(turn.result.answer,answer)
    const prose='第二条发生于 01:56:50，上报设备为 '+id+'。'
    assert.deepEqual(readableReply(prose),{text:'第二条发生于 01:56:50，上报设备（尾号 0005）。',original:prose})
})
const run='4257979b-a537-4276-ab4c-256be8c77d08',task='2128501050037096450'
test('ordinary replies keep names, counts and original lookup references in separate views',()=>{
    const raw='标注任务「试标」 #'+task+' 当前状态 PILOT_REVIEW。已预测 2 张。\n运行 #'+run+' 当前状态：正常结束。接收帧数 1542，检测次数 118。'
    const result=readableReply(raw)
    assert.equal(result.original,raw)
    assert.match(result.text,/试标待复查。已预测 2 张/)
    assert.match(result.text,/1542，检测次数 118/)
    assert.doesNotMatch(result.text,/212850105|4257979b|PILOT_REVIEW/)
    assert.equal(readableReply('当前有 21 台设备。').original,'')
})
test('confirmations retain a disambiguating suffix and the entire original is available',()=>{
    assert.match(readableReply('将删除任务 #'+task+'。',{confirmation:true}).text,/尾号 6450/)
    assert.equal(readableReply('删除任务 #'+task,{confirmation:true}).original,'删除任务 #'+task)
    assert.equal(wantsIdentifiers('请给我完整编号'),true)
    assert.match(readableReply('运行 #'+run,{explicit:true}).text,/4257979b/)
})
test('list positions survive and names, numeric measurements, versions and links stay intact',()=>{
    const url='https://example.test/view/#'+task
    const raw='1. '+task+' · 2026-12-03 · 未戴安全帽\n「样本 #12」 '+url+' 0.5 192.168.0.1'
    assert.equal(readableReply(raw).text,'1. 2026-12-03 · 未戴安全帽\n「样本 #12」 '+url+' 0.5 192.168.0.1')
    assert.equal(readableReply('运行 '+run+' 已结束').text,'运行已结束')
})
test('same-name selectable options keep their original targets',()=>{
    const r=withReplyChoices({data:{answer:'选择'}},'请选择项目。',[{label:'夜巡',value:'#1'},{label:'夜巡',value:'#2'}])
    assert.deepEqual(r.data.replyChoices,[{label:'夜巡（选项 1）',value:'#1'},{label:'夜巡（选项 2）',value:'#2'}])
})
test('receipt metadata is kept in details while account, assignee and role stay readable',()=>{
    const raw='当前登录账号 林青，用户编号 12，租户编号 000000。\n角色：巡检员'
    assert.deepEqual(readableReply(raw),{text:'当前登录账号 林青。\n角色：巡检员',original:raw})
    assert.equal(readableReply('门岗告警已转办给 林青，任务编号 WO-2026-19。').text,'门岗告警已转办给 林青。')
    assert.equal(readableReply(raw,{explicit:true}).text,raw)
    for(const value of ['模型版本 2.1','设备编号 3 的摄像头','运行次数 12']) {
        const text='现场记录，'+value+'。'
        assert.equal(readableReply(text).text,text)
    }
})

test('package receipts keep the frozen reference available without asking users to read a UUID',()=>{
    const raw='训练包已就绪。已检查 8 张图片。固定引用 vls-dataset://'+run
    assert.equal(readableReply(raw).text,'训练包已就绪。已检查 8 张图片。可在训练任务中选择这个训练包。')
    assert.equal(readableReply(raw).original,raw)
    assert.equal(readableReply(raw,{explicit:wantsIdentifiers('请给我完整固定引用')}).text,raw)
})

test('technical round and dispatch references stay out of ordinary status replies',()=>{
    const raw='执行轮次 '+run+'。下发批次 '+task+'，请求 '+run+'。'
    const result=readableReply(raw)
    assert.equal(result.text,'已有执行记录。已登记下发请求。')
    assert.equal(result.original,raw)
    assert.equal(readableReply(raw,{explicit:true}).text,raw)
})

test('event reports keep list positions and readable device names; colliding protocol references remain distinct',()=>{
    const a='AETY-00-89NN-9AO4-00000005', b='AETY-00-89NN-9AO4-00010005'
    const raw=['1. 00:03 · 攀高 · 上报设备 '+a,'2. 00:02 · 攀高 · 上报设备 '+b,'3. 00:01 · 攀高 · 上报设备 东门摄像机'].join('\n')
    const r=readableReply(raw)
    assert.equal(r.text,'1. 00:03 · 攀高 · 上报设备（尾号 00005）\n2. 00:02 · 攀高 · 上报设备（尾号 10005）\n3. 00:01 · 攀高 · 上报设备 东门摄像机')
    assert.equal(r.original,raw)
    assert.equal(readableReply(raw,{explicit:true}).text,raw)
})

test('device selection keeps the shown position and preserves full protocol references for explicit lookup',()=>{
    const raw='2. OORT Camera · AETY-00-225T-S4AY-00000007 · 在线  [VLSTREAM:9]'
    assert.deepEqual(readableReply(raw),{text:'2. OORT Camera · 在线',original:raw})
    assert.equal(readableReply(raw,{explicit:true}).text,raw)
})

test('verified artifact sizes remain visible and full digests can be inspected on demand', () => {
    const raw = 'PT 已核对 32 字节，SHA-256 ' + 'ab'.repeat(32) + '。'
    assert.deepEqual(readableReply(raw), {text:'PT 已核对 32 字节。',original:raw})
    assert.equal(readableReply(raw,{showDigests:true}).text,raw)
})

test('classification action receipts keep names and hide parenthesized business IDs',()=>{
    const id='2128541554153930753'
    const name='“工地（ID 123）”'
    const original='已创建算法分类'+name+'（ID '+id+'）。'
    assert.deepEqual(readableReply(original),{text:'已创建算法分类'+name+'。',original})
    assert.match(readableReply(original,{confirmation:true}).text,/尾号 0753/)
    assert.equal(readableReply(original,{explicit:true}).text,original)
})

test('single tenant event list hides composite record identifiers only in the displayed list',()=>{
    const raw='2. 门口-20261204-11 · 2026-12-04 01:35:49 · 攀高 · 上报设备 门口'
    assert.equal(readableReply(raw).text,'2. 2026-12-04 01:35:49 · 攀高 · 上报设备 门口')
    assert.equal(readableReply(raw).original,raw)
    assert.equal(readableReply(raw,{explicit:true}).text,raw)
})

test('named deletion previews retain impact and the raw target, ordinal selections remain distinguishable',()=>{
    const raw='删除数据集“车间缺陷演示”（ID '+task+'）。含 0 个样本、0 个版本。'
    const shown=readableReply(raw,{confirmation:true,question:'删除数据集「车间缺陷演示」'})
    assert.deepEqual(shown,{text:'删除数据集“车间缺陷演示”。含 0 个样本、0 个版本。',original:raw})
    assert.match(readableReply(raw,{confirmation:true,question:'删除第二个数据集'}).text,/尾号 6450/)
    assert.equal(readableReply(raw,{explicit:true,confirmation:true}).text,raw)
})
test('same-name devices with colliding last digits stay distinguishable without changing list positions',()=>{
    const raw='1. 门口 · AETY-00-AA-BB-00010005 · 在线  [VLSTREAM:1]\n2. 门口 · AETY-00-AA-BB-00000005 · 离线  [VLSTREAM:2]'
    assert.equal(readableReply(raw).text,'1. 门口（尾号 10005） · 在线\n2. 门口（尾号 00005） · 离线')
})

test('WVP summary rows preserve order, statuses and the ability to inspect protocol names',()=>{
    const original='当前可见 3 台。\n列出 3 台\nOORT Camera（在线）\nAETY-00-NJN2-WJUB-00000100（状态未知）\nOORT Camera（离线）'
    assert.deepEqual(readableReply(original),{text:'当前可见 3 台。\n列出 3 台\n1. OORT Camera（在线）\n2. 设备（尾号 0100）（状态未知）\n3. OORT Camera（离线）',original})
    assert.equal(readableReply(original,{explicit:true}).text,original)
})

test('continued device pages display absolute positions and keep the raw protocol name in details',()=>{
    assert.match(readableReply('继续上一份设备列表，从第 21 台开始。\n列出 1 台\n北门（在线）').text,/21\. 北门/)
    const raw='刚才列表的第 20 台是“AETY-00-NJN2-WJUB-00000100”，当前离线。'
    assert.deepEqual(readableReply(raw),{text:'刚才列表的第 20 台是设备（尾号 0100），当前离线。',original:raw})
})

test('event work order receipts keep internal references only in the original',()=>{
    for(const action of ['已确认并创建','已关联']){
        const raw='事件 qaf32d94-20261204-1 '+action+'工单 6f6ed13c03，流程实例 '+run+'。'
        assert.deepEqual(readableReply(raw),{text:'事件'+action+'工单。',original:raw})
        assert.equal(readableReply(raw,{explicit:true}).text,raw)
    }
})

test('preview choices retain the visible device label and hide protocol row keys',()=>{
    const raw='1. 192.168.70.11 · ONVIF:30 · 在线  [ONVIF:30]\n2. 大华 · 123456789 · 状态未知  [DAHUA:4]'
    assert.deepEqual(readableReply(raw),{text:'1. 192.168.70.11 · 在线\n2. 大华 · 状态未知',original:raw})
    assert.equal(readableReply(raw,{explicit:true}).text,raw)
})

test('archive choices retain times and playback receipts retain frame evidence without UUIDs',()=>{
    const raw='1. 11:34:22 – 11:34:35 · '+run+'\n东门（ONVIF:31） 的片段 '+run+' 正在回放，分辨率 640×360。'
    assert.deepEqual(readableReply(raw),{text:'1. 11:34:22 – 11:34:35\n东门的录像片段正在回放，分辨率 640×360。',original:raw})
    assert.equal(readableReply(raw,{explicit:true}).text,raw)
})
test('training file receipts preserve the raw digest for details and explicit checksum questions',()=>{
    const hash='af'.repeat(32)
    const raw='PT 已从当前 VLS 实际读取 51980242 字节，SHA-256 '+hash+'。'
    assert.deepEqual(readableReply(raw),{text:'PT 已从当前 VLS 实际读取 51980242 字节，文件校验通过。',original:raw})
    assert.deepEqual(readableReply(raw,{showDigests:true}),{text:raw,original:''})
})
