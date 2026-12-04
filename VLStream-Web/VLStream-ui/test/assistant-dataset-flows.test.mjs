import test from 'node:test'
import assert from 'node:assert/strict'
import { checkVersionPackage, selectListedImport, isBoundImportResponse, continuesTrainingReadiness, createAssistantDatasetFlows, remoteImportProgress, startsDatasetFlow } from '../src/utils/assistantDatasetFlows.mjs'
import { createNativeRouter } from '../src/utils/assistantNativeRouter.mjs'

const project = { id: '9007199254740999', annotationName: '夜巡', projectCode: 'NIGHT' }
const reference = 'vls-dataset://12345678-abcd-1234-abcd-123456789abc'
test('training package status belongs to the frozen version and original dataset',async()=>{
    const refs=[{number:2,dataset:'42',version:'700'}]
    const check=async(rows,version=null)=> (await checkVersionPackage(refs,version,async d=>{assert.equal(d,'42');return rows},()=>true)).data.answer
    const row={id:'700',annotationId:'42',versionNumber:2,trainingPackageReady:false}
    assert.match(await check([row,{...row,id:'701',versionNumber:3,trainingPackageReady:true}]),/尚未登记/)
    assert.match(await check([{...row,trainingPackageReady:true}]),/已登记就绪/)
    assert.match(await check([{...row,annotationId:'99'}]),/未核实/)
    assert.match(await check([{...row,trainingPackageReady:undefined}]),/未核实/)
    assert.match(await check([row],1),/指定一个/)
})
function fixture(overrides = {}) {
    const actions = []
    const api = {
        getDataProject: async () => project,
        listDataProjects: async () => ({ records: [project], total: 1 }),
        generateTrainingDataset: async id => {
            actions.push(id)
            return { data: { status: 'READY', datasetId: id, reference, checkedImages: 4 } }
        },
        ...overrides,
    }
    const handle = createAssistantDatasetFlows(async () => api)
    return { actions, send: (question, conversationId = 'one', allowed = true) =>
        handle({ question, conversationId }, allowed, () => true) }
}

function importRetryFixture(overrides = {}) {
    const job = {id:'9123456789012345678', datasetId:project.id, filename:'night.zip', importType:'local',
        expectedSha256:'a'.repeat(64), retryRevision:0, jobState:'PARTIAL', importedFiles:2, skippedFiles:0, failedFiles:1}
    const writes = [], reads = []
    const {send} = fixture({
        listDatasetImports:async () => [job, {...job,id:'42',filename:'finished.png',jobState:'COMPLETED'}],
        getDatasetUpload:async id => { assert.equal(id,job.id); reads.push(id); return {job:{...job}} },
        retryDatasetImport:async (id, revision) => {
            assert.equal(revision, job.retryRevision)
            writes.push(id); job.jobState = 'QUEUED'; return '已重新排队'
        },
        ...overrides,
    })
    return {send,job,reads,writes}
}

const checked = { status:'CHECKED', datasetId:project.id, jobId:'check-17', checkedImages:4,
    corrections:[], repartitioned:false }
const ready = { status:'READY', datasetId:project.id, jobId:'pack-21', checkedImages:4, reference }

test('runs an explicitly conditional package against the current files and returns its immutable reference', async () => {
    const calls = []
    const {send, actions} = fixture({checkTrainingReadiness:async (id, generate) => {
        calls.push([id, generate]); return {data:ready}
    }})
    const result = await send('对数据集「夜巡」先检查能否训练，没问题再生成固定训练包')
    assert.match(result.data.answer, /4 张.*vls-dataset:\/\//)
    assert.deepEqual(calls, [[project.id, true]])
    assert.deepEqual(actions, [])
})

test('training eligibility questions, negations and hypothetical packaging stay read-only', async () => {
    const calls = []
    const {send} = fixture({checkTrainingReadiness:async (id, generate) => {
        calls.push([id, generate]); return {data:checked}
    }})
    for (const phrase of ['数据集「夜巡」现在能不能训练？','检查「夜巡」是否能生成训练包',
        '检查「夜巡」能否训练，没问题也不要自动生成训练包','仅检查「夜巡」能不能训练，暂时不生成训练包',
        '先检查「夜巡」能否训练，不合格就生成训练包']) {
        assert.equal((await send(phrase)).data.readinessPreview, true, phrase)
    }
    assert.ok(calls.every(([id, generate]) => id === project.id && generate === false))
})

test('a follow-up that also names the packaging operation is bound to the original project and check in the router', async () => {
    const calls = []
    const api = {getDataProject:async id => {assert.equal(id, project.id); return project},
        checkTrainingReadiness:async (id, generate) => {calls.push([id, generate]); return {data:{...checked, repartitioned:true}}},
        generateCheckedDataset:async (id, jobId) => {calls.push([id, jobId]); return {data:ready}}}
    const handle = createAssistantDatasetFlows(async () => api)
    const dispatch = createNativeRouter([{id:'datasets',starts:startsDatasetFlow,continues:continuesTrainingReadiness,
        run:(body,ctx) => handle(body, true, ctx.current)}])
    let previous
    const say = async question => {
        const result = await dispatch({question,conversationId:'one'}, previous, {current:() => true})
        previous = result?.data
        return previous
    }
    assert.match((await say('先检查我的数据集能不能训练，没问题再生成固定训练包')).answer, /数据集完整名称/)
    assert.match((await say('#' + project.id)).answer, /需要备份并重新划分/)
    assert.deepEqual(calls, [[project.id, true]])
    assert.match((await say('生成训练包')).answer, /训练包已就绪/)
    assert.deepEqual(calls, [[project.id, true], [project.id, checked.jobId]])
    assert.equal(await say('确认'), undefined)
})

test('an extra class quota or extra action cannot silently become a generic pass-and-publish request', async () => {
    const flags = []
    const {send, actions} = fixture({checkTrainingReadiness:async (id, generate) => {
        flags.push(generate); return {data:checked}
    }})
    for (const phrase of ['检查「夜巡」能否训练，并且至少有500张有车的图，没问题再生成固定训练包',
        '检查「夜巡」能否训练，通过后生成训练包并删除原数据集']) {
        const result = await send(phrase)
        assert.match(result.data.answer, /常规训练条件.*额外条件/)
        assert.equal(result.data.readinessPreview, undefined)
        assert.equal(await send('确认'), null)
    }
    assert.deepEqual(flags, [false, false])
    assert.deepEqual(actions, [])
})

test('blocked and mismatched receipts, revocation and cancellation never continue to publication', async () => {
    let result = {...checked, status:'BLOCKED', errors:[{imageId:'84', name:'bad.png', reason:'图片读取或解码失败'}]}
    const {send, actions} = fixture({checkTrainingReadiness:async () => ({data:result})})
    const ask = () => send('检查数据集「夜巡」能否训练')
    assert.match((await ask()).data.answer, /bad.png #84 图片读取或解码失败/)
    assert.equal(await send('确认'), null)
    result = {...checked, datasetId:'2'}
    await assert.rejects(ask(), /回执不完整/)
    result = checked
    await ask()
    assert.equal(await send('确认','one',false), null)
    await ask()
    assert.equal(await send('确认','other'), null)
    await ask()
    assert.match((await send('取消')).data.answer, /已取消/)
    assert.equal(await send('按这次检查生成'), null)
    assert.deepEqual(actions, [])
})

test('a disconnected poll recovers the exact accepted job without starting a second package', async () => {
    const calls = []
    const {send} = fixture({checkTrainingReadiness:async () => {
        calls.push('submit')
        throw Object.assign(new Error('timeout'), {datasetJobId:'pack-21'})
    }, readTrainingJob:async (id, jobId) => {calls.push([id,jobId]); return {data:ready}}})
    const pending = await send('对数据集「夜巡」先检查能否训练，通过后生成固定训练包')
    assert.equal(pending.data.readinessJob, true)
    assert.match(pending.data.answer, /pack-21/)
    assert.equal(continuesTrainingReadiness('查询原任务结果', pending.data), true)
    assert.match((await send('查询原任务结果')).data.answer, /vls-dataset:\/\//)
    assert.deepEqual(calls, ['submit',[project.id,'pack-21']])
    assert.equal(await send('查询原任务结果'), null)
})

test('a missing first acknowledgement invites verification and never claims successful publication', async () => {
    const {send} = fixture({checkTrainingReadiness:async () => {throw Error('Network Error')}})
    const result = await send('先检查「夜巡」能否训练，没问题再生成训练包')
    assert.match(result.data.answer, /尚未收到生成回执.*版本记录/)
    assert.equal(result.data.readinessJob, undefined)
    assert.equal(await send('确认'), null)
})

test('retry lists only failed input, binds the shown project, file and counts and rechecks the original job', async () => {
    const {send,job,reads,writes} = importRetryFixture()
    const list = await send('重试项目 #' + project.id + ' 的导入工单')
    assert.match(list.data.answer, /night\.zip/)
    assert.doesNotMatch(list.data.answer, /finished\.png/)
    const preview = await send('#' + job.id)
    assert.match(preview.data.answer,/夜巡[\s\S]*night\.zip[\s\S]*PARTIAL[\s\S]*成功 2[\s\S]*失败 1[\s\S]*同一工单重新排队/)
    assert.equal(writes.length,0)
    assert.match((await send('确认执行')).data.answer,/已受理[\s\S]*QUEUED/)
    assert.deepEqual(writes,[job.id])
    assert.deepEqual(reads,[job.id,job.id,job.id])
    assert.equal(await send('确认执行'),null)
})

test('retry accepts the original job ID directly and consumes consent after a changed file or latest attempt', async () => {
    const {send,job,writes} = importRetryFixture()
    await send('重试刚才失败的导入任务')
    assert.match((await send('工单 #' + job.id)).data.answer,/夜巡[\s\S]*night\.zip/)
    job.expectedSha256 = 'b'.repeat(64)
    assert.match((await send('确认执行')).data.answer,/已变化/)
    await send('重试导入任务 #' + job.id)
    job.jobState = 'PROCESSING'
    assert.match((await send('确认执行')).data.answer,/PROCESSING/)
    assert.match((await send('重试导入任务 #' + job.id)).data.answer,/仅 FAILED 或 PARTIAL/)
    assert.deepEqual(writes,[])
})

test('retry rejects a foreign project, changed authorization, expired jobs and video frame tasks', async () => {
    const {send,job,writes} = importRetryFixture()
    job.datasetId = '22'
    await assert.rejects(send('重试数据集「夜巡」的导入任务 #' + job.id),/原导入工单/)
    job.datasetId = project.id
    await send('重试失败的导入工单 #' + job.id)
    assert.equal(await send('确认执行','one',false),null)
    assert.equal(await send('确认执行','two'),null)
    job.expiresAt = '2000-01-01T00:00:00Z'
    assert.match((await send('重试导入任务 #' + job.id)).data.answer,/已过期/)
    delete job.expiresAt
    job.importType = 'video-frames'
    assert.match((await send('重试导入任务 #' + job.id)).data.answer,/文件导入任务/)
    assert.deepEqual(writes,[])
})

test('retry reads the original status after losing the reply, without resubmission or assumed success', async () => {
    let submissions = 0
    const {send,job} = importRetryFixture({retryDatasetImport:async () => {
        submissions++; job.jobState = 'FAILED'; throw Error('net::ERR_CONNECTION_RESET')
    }})
    await send('重试导入工单 #' + job.id)
    const receipt = await send('确认执行')
    assert.match(receipt.data.answer,/回执未核实[\s\S]*FAILED/)
    assert.equal(await send('确认执行'),null)
    assert.equal(submissions,1)
})

test('a directory retry discloses re-enumeration and never presents the old counts as the new run', async () => {
    const {send,job} = importRetryFixture()
    job.importType = 's3-directory'
    assert.match((await send('重试导入任务 #' + job.id)).data.answer,/重新列举原目录/)
    const receipt = await send('确认执行')
    assert.match(receipt.data.answer,/QUEUED/)
    assert.doesNotMatch(receipt.data.answer,/成功 2/)
})

test('a new attempt that reaches the same failure invalidates an earlier confirmation', async () => {
    const {send,job,writes} = importRetryFixture()
    await send('重试导入任务 #' + job.id)
    job.retryRevision++
    assert.match((await send('确认执行')).data.answer,/已变化/)
    assert.deepEqual(writes,[])
})

function qualityFixture(overrides = {}) {
    const samples = [
        {id:'9034567890123456789', imageName:'sample.png', qualityStatus:'pending', datasetSplit:'train', qualityNote:'旧备注'},
        {id:'9034567890123456788', imageName:'sample.png', qualityStatus:'accepted', datasetSplit:'unassigned', qualityNote:''},
    ]
    const writes = [], reads = []
    const {send} = fixture({
        reviewDataSamples:async (id,count) => { reads.push({id,count}); return [...samples].slice(0,count) },
        getDataSample:async (id,sample) => { assert.equal(id,project.id); return samples.find(row => row.id === sample) },
        batchDataSamples:async (id,change) => {
            writes.push({id,change})
            const row = samples.find(s => s.id === change.ids[0])
            row.qualityStatus = change.action
            row.qualityNote = change.note
            if (['low','excluded'].includes(change.action)) row.datasetSplit = 'unassigned'
        },
        ...overrides,
    })
    return {send,samples,writes,reads}
}

test('random review asks for an allowed count and pins the precise displayed order across turns', async () => {
    const {send,samples,writes,reads} = qualityFixture()
    assert.match((await send('为数据集「夜巡」抽检样本')).data.answer, /1 至 50/)
    assert.match((await send('51个')).data.answer, /1 至 50/)
    const result = await send('两个')
    assert.match(result.data.answer, /随机抽到 2 个/)
    assert.deepEqual(reads,[{id:project.id,count:2}])
    assert.equal((await send('sample.png')).data.qualitySample, undefined)
    const first = samples[0].id
    samples.reverse()
    const detail = await send('查看第一张')
    assert.deepEqual(detail.data.qualitySample,{project:project.id,sample:first})
    assert.match((await send('把第一个标为低质量')).data.answer, /退出训练划分/)
    assert.equal(writes.length,0)
    assert.match((await send('确认执行')).data.answer, /低质量[\s\S]*未划分[\s\S]*旧备注/)
    assert.deepEqual(writes[0],{id:project.id, change:{ids:[first], action:'low', note:'旧备注',
        expected:{imageName:'sample.png',qualityStatus:'pending',qualityNote:'旧备注',datasetSplit:'train',datasetPath:''}}})
    await send('确认执行')
    assert.equal(writes.length,1)
})

test('ordinary review updates immediately, preserving notes unless explicitly cleared', async () => {
    const {send,samples,writes} = qualityFixture()
    await send('从数据集「夜巡」随机抽检一个样本')
    assert.match((await send('把第一张标为合格，清空备注')).data.answer, /已从原样本核实/)
    assert.equal(writes.length,1)
    assert.equal(samples[0].qualityNote,'')
    assert.match((await send('把第一张标为合格')).data.answer, /已是这个状态/)
    assert.equal(writes.length,1)
})

test('a preexisting media preview or a newly frozen package cannot authorize a stale edit', async () => {
    let datasetPath = ''
    const {send,samples,writes} = qualityFixture({getDataProject:async()=>({...project,datasetPath})})
    await send('抽查数据集「夜巡」中两个样本')
    await send('看第一张')
    samples[0].qualityNote = '刚补充的审核意见'
    assert.match((await send('标为低质量，清空备注')).data.answer,/重新选择/)
    await send('把第一张标为低质量')
    datasetPath = reference
    assert.match((await send('确认执行')).data.answer,/训练引用已变化/)
    assert.equal(writes.length,0)
})

test('review detects changed data, requires approval for active packages and clears authority after account change', async () => {
    const {send,samples,writes} = qualityFixture({getDataProject:async()=>({...project,datasetPath:reference})})
    await send('为数据集「夜巡」抽检2个样本')
    assert.match((await send('把第一个标为合格，原因：边缘清楚')).data.answer,/训练引用将失效/)
    samples[0].qualityNote = '另一人已复核'
    assert.match((await send('确认执行')).data.answer,/已变化/)
    assert.equal(writes.length,0)
    await send('把第一个标为低质量')
    assert.equal(await send('确认执行','one',false),null)
    assert.equal(await send('确认执行','two'),null)
    assert.equal(writes.length,0)
})

test('automatic inspection targets only the selected ID, distinguishes media failure and verifies stored findings', async () => {
    const sample = {id:'19',imageName:'b.png',qualityStatus:'pending',datasetSplit:'unassigned'}
    const checks = [], pages = []
    const {send} = qualityFixture({
        listDataSamples:async(id,query)=>{pages.push(query); return {total:1,records:[sample]}},
        getDataSample:async()=>({...sample}),
        checkDataSamples:async(id,ids)=>{
            checks.push(ids)
            Object.assign(sample,{qualityStatus:'low',qualityIssues:'文件缺失',qualityCheckedAt:'2026-12-02'})
            return {results:[{id:'19',success:false,issues:sample.qualityIssues}]}
        },
    })
    assert.match((await send('查看数据集「夜巡」中待检查的图片')).data.answer,/共 1 个/)
    assert.equal(pages[0].qualityStatus,'pending')
    assert.equal(pages[0].mediaType,'image')
    await send('自动质检 #999')
    assert.deepEqual(checks,[])
    assert.match((await send('自动质检第一个')).data.answer,/自动检查/)
    assert.deepEqual(checks,[])
    assert.match((await send('确认执行')).data.answer,/读取素材失败[\s\S]*文件缺失/)
    assert.deepEqual(checks,[['19']])
})
test('guides missing target, resolves exact project, waits for consent, and returns the actual artifact', async () => {
    const { actions, send } = fixture()
    assert.match((await send('请帮我生成训练包')).data.answer, /完整名称/)
    assert.match((await send('夜巡')).data.answer, /确认执行/)
    assert.deepEqual(actions, [])
    assert.match((await send('确认执行')).data.answer, new RegExp(reference))
    assert.deepEqual(actions, [project.id])
    assert.equal(await send('确认执行'), null)
})
test('conversations and permissions cannot reuse an earlier preview', async () => {
    const { actions, send } = fixture()
    await send('为数据集「夜巡」生成训练包')
    assert.equal(await send('确认执行', 'other'), null)
    await send('为数据集「夜巡」生成训练包')
    assert.equal(await send('确认执行', 'one', false), null)
    assert.deepEqual(actions, [])
})
test('ambiguous, truncated, or changed selection cannot silently run a write', async () => {
    const { actions, send } = fixture({
        listDataProjects: async () => ({ records: [project], total: 21 }),
        getDataProject: async () => ({ ...project, annotationName: '更名' }),
    })
    assert.match((await send('为数据集「夜巡」生成训练包')).data.answer, /请回复.*#ID/)
    await send('#' + project.id)
    await send('取消')
    assert.deepEqual(actions, [])
})
test('blocked report preserves validation failure', async () => {
    const { send } = fixture({ viewTrainingDatasetReport: async () => ({
        data: { datasetId: project.id, status: 'BLOCKED', errors: [{ message: '图片无法解码' }] },
    }) })
    assert.match((await send('查看数据集「夜巡」的训练包检查报告')).data.answer, /未通过。图片无法解码/)
})
test('restores the exact selected version after confirmation and reports the new saved version', async () => {
    const writes = []
    const { send } = fixture({
        listDataVersions: async () => [{ id: '12', versionNumber: 2, versionName: '清洗前' }],
        restoreDataVersion: async (id, version) => { writes.push([id, version]); return { id: '13', versionNumber: 3, versionName: '回退至 V2' } },
    })
    assert.match((await send('把数据集「夜巡」恢复到历史版本')).data.answer, /V2/)
    assert.match((await send('V2')).data.answer, /备份后恢复/)
    assert.deepEqual(writes, [])
    assert.match((await send('确认执行')).data.answer, /V3/)
    assert.deepEqual(writes, [[project.id, '12']])
})

test('splits only after validating the ratio and confirmation; reports persisted counts', async () => {
    const writes = []
    const { send } = fixture({ splitDataSamples: async (id, params) => {
        writes.push([id, params.trainPercent])
        return { id:'22', versionNumber:2, trainCount:6, validationCount:2 }
    } })
    assert.match((await send('为数据集「夜巡」划分样本')).data.answer, /比例/)
    assert.match((await send('10:0')).data.answer, /整数百分比/)
    assert.match((await send('8:2')).data.answer, /80%\/20%/)
    assert.deepEqual(writes, [])
    assert.match((await send('确认执行')).data.answer, /V2，训练样本 6，验证样本 2/)
    assert.deepEqual(writes, [[project.id,80]])
})

test('local upload binds the file chooser to its exact project and supported format', async () => {
    const { send } = fixture()
    await send('为数据集「夜巡」导入本地文件')
    assert.match((await send('YOLO')).data.answer, /支持的标注格式/)
    assert.deepEqual((await send('VLS 归档')).data.attachment, { id: project.id, name:'夜巡', format:'vls' })
})

test('remote directory import checks the source prefix, previews the scope and submits one job', async () => {
    const calls = []
    const { send } = fixture({
        listDatasetSources: async () => ({total:1,records:[{id:'23',name:'素材',sourceType:'s3',keyPrefix:'train/'}]}),
        importRemoteDataset: async payload => { calls.push(payload); return { id:'24', datasetId:project.id, jobState:'QUEUED' } },
    })
    assert.match((await send('为数据集「夜巡」从S3导入')).data.answer, /素材 #23/)
    await send('#23')
    assert.match((await send('目录 other/')).data.answer, /所选来源范围/)
    assert.match((await send('目录 train/images/')).data.answer, /全部兼容文件/)
    assert.deepEqual(calls, [])
    assert.match((await send('确认执行')).data.answer, /导入任务 24，当前状态 QUEUED/)
    assert.equal(await send('确认执行'), null)
    assert.deepEqual(calls,[{datasetId:project.id,sourceId:'23',path:'train/images/',directory:true,annotationFormat:'none'}])
})

test('an in-chat S3 registration resumes only a newly visible S3 source by its exact ID', async () => {
    const sources = [{id:'23',name:'同名来源',sourceType:'s3',keyPrefix:'old/'}]
    const imports = []
    const {send} = fixture({
        listDatasetSources:async () => ({records:sources, total:sources.length}),
        importRemoteDataset:async payload => {imports.push(payload); return {id:'41',datasetId:project.id,jobState:'QUEUED'}},
    })
    assert.match((await send('为数据集「夜巡」从S3导入')).data.answer, /登记 S3 来源/)
    const registration = await send('登记 S3 来源')
    assert.ok(registration.data.s3Registration.expiresAt > Date.now())
    assert.deepEqual(Object.keys(registration.data.s3Registration), ['expiresAt'])
    sources.unshift({id:'31',name:'同名来源',sourceType:'s3',keyPrefix:'authorized/'})
    assert.match((await send('#31')).data.answer, /#31.*文件 对象键/)
    assert.match((await send('文件 old/a.png')).data.answer, /所选来源范围/)
    assert.match((await send('文件 authorized/a.png')).data.answer, /标注格式/)
    assert.match((await send('无标注')).data.answer, /确认执行/)
    await send('确认执行')
    assert.deepEqual(imports, [{sourceId:'31',datasetId:project.id,path:'authorized/a.png',directory:false,annotationFormat:'none'}])
})

test('closed registration and unavailable or foreign source receipts only refresh the authorized directory', async () => {
    const {send} = fixture({listDatasetSources:async () => ({records:[
        {id:'20',name:'已授权的 S3',sourceType:'s3'},{id:'21',name:'公开来源',sourceType:'public'}],total:2})})
    const open = async () => {await send('为数据集「夜巡」从S3导入'); await send('登记 S3 来源')}
    for (const response of ['刷新来源', '#99','#21']) {
        await open()
        assert.match((await send(response)).data.answer, /已授权的 S3 #20/)
    }
    await open()
    assert.equal(await send('#20','two'), null)
})

test('remote import progress only reports terminal counts from the original project, source and job', () => {
    const expected = {jobId:'78',datasetId:project.id,sourceId:'31',importType:'s3-directory'}
    const job = {id:'78',datasetId:project.id,sourceId:'31',importType:'s3-directory',jobState:'PROCESSING'}
    assert.equal(remoteImportProgress(expected,job).complete, false)
    Object.assign(job,{jobState:'PARTIAL',importedFiles:2,skippedFiles:1,failedFiles:3})
    assert.deepEqual(remoteImportProgress(expected,job), {complete:true,text:'部分导入。成功 2，跳过 1，失败 3。'})
    for (const change of [{datasetId:'2'},{id:'99'},{sourceId:'3'},{importType:'public'},{jobState:'UNKNOWN'},{failedFiles:null}]) {
        assert.throws(() => remoteImportProgress(expected,{...job,...change}))
    }
})

test('adding a manual box preserves existing regions, checks bounds and passes the displayed revision',async()=>{
    const previous = {labelId:'9',x:1,y:1,width:3,height:3}
    const annotation = {imageId:'19',imageName:'image.png',width:64,height:64,labels:[{id:'9',name:'面板'}],
        annotationType:'object_detection',revision:'old',regions:[previous]}
    const fixtureApi = {
        listDataSamples:async()=>({records:[{id:'19',imageName:'image.png'}],total:1}),
        getDatasetAnnotation:async()=>({...annotation}),
        saveDatasetAnnotation:async (projectId,sampleId,edit)=>{
            assert.equal(projectId,project.id)
            assert.equal(sampleId,'19')
            assert.equal(edit.revision,'old')
            assert.deepEqual(edit.boxes[0],previous)
            annotation.regions=edit.boxes
            annotation.revision='new'
        },
    }
    const {send}=fixture(fixtureApi)
    await send('为数据集「夜巡」标注样本')
    await send('#19')
    assert.match((await send('添加框 面板 50 50 24 24')).data.answer,/原图范围/)
    await send('添加框 面板 16 16 32 32')
    assert.equal(annotation.revision,'old')
    assert.match((await send('确认执行')).data.answer,/2 条标注/)
    assert.equal(annotation.revision,'new')
})

test('trainable image minimum uses the actual checked working set and binds publication to that check',async()=>{
    const calls=[]
    const {send}=fixture({checkTrainingReadiness:async(id,gen)=>{calls.push(gen);return {data:checked}},
        generateCheckedDataset:async(id,job)=>{calls.push(job);return {data:ready}}})
    const ask=n=>'先检查数据集「夜巡」能不能训练，至少'+n+'张可训练图片才生成固定训练包'
    assert.match((await send(ask(5))).data.answer,/4 张.*少于要求的 5 张.*还差 1 张.*未生成/)
    assert.equal(await send('确认'),null)
    assert.match((await send(ask(4))).data.answer,/已达到至少 4 张.*按这次检查生成/)
    assert.deepEqual(calls,[false,false])
    assert.match((await send('按这次检查生成')).data.answer,/已就绪/)
    assert.deepEqual(calls,[false,false,checked.jobId])
})

test('a package comparison uses its receipted version even when someone has since created a newer version',async()=>{
    const pairs=[]
    const {send}=fixture({viewTrainingDatasetReport:async()=>({data:{...ready,versionId:'42'}}),
        listDataVersions:async()=>[3,2,1].map(n=>({id:String(40+n),versionNumber:n,annotationId:project.id})),
        compareDataVersion:async(...ids)=>{pairs.push(ids);return {added:[],removed:[],changed:[],configurationChanged:false,labelsChanged:false}}})
    assert.equal((await send('查看数据集「夜巡」训练包报告')).data.packageVersion,true)
    assert.match((await send('这版和上一版差了什么？')).data.answer,/V1 → V2.*新增 0/)
    assert.deepEqual(pairs,[[project.id,'41','42']])
})
test('reports without a frozen version ID do not guess one from the newest list row',async()=>{
    const {send}=fixture({viewTrainingDatasetReport:async()=>({data:ready})})
    assert.equal((await send('查看数据集「夜巡」训练包报告')).data.packageVersion,undefined)
    assert.equal(await send('这版和上一版差了什么？'),null)
})

test('import history separates live state from verified counts and rejects another project',async()=>{
    const rows=[{datasetId:project.id,filename:'night.zip',jobState:'QUEUED',importedFiles:10,skippedFiles:0,failedFiles:0},
        {datasetId:project.id,filename:'day.zip',jobState:'COMPLETED',importedFiles:0,skippedFiles:24,failedFiles:0},
        {datasetId:project.id,filename:'lost.zip',jobState:'FAILED'}]
    const {send}=fixture({listDatasetImports:async()=>rows})
    const q='查询数据集「夜巡」的导入记录'
    const answer=(await send(q)).data.answer
    assert.match(answer,/night.zip · 等待导入。尚无最终处理数量/)
    assert.match(answer,/day.zip · 导入完成。成功 0，跳过 24，失败 0/)
    assert.match(answer,/lost.zip · 导入失败。本次处理数量尚未核实/)
    assert.doesNotMatch(answer,/成功 10|9007199254740999/)
    rows[0].datasetId='other'
    await assert.rejects(send(q),/未能核对/)
})

test('abandoning a cancel preview leaves the upload intact; confirmation targets the same verified attempt',async()=>{
    const calls=[]
    const {job,send}=importRetryFixture({cancelConfirmedDatasetImport:async(...args)=>{calls.push(args);job.jobState='CANCELLED'}})
    job.jobState='QUEUED'
    const q='取消项目「夜巡」的导入任务 #'+job.id
    assert.match((await send(q)).data.answer,/已入库的样本会保留/)
    assert.match((await send('取消')).data.answer,/已取消本次办理/)
    assert.deepEqual(calls,[])
    await send(q);job.retryRevision++
    assert.match((await send('确认执行')).data.answer,/已变化/)
    await send(q)
    assert.match((await send('确认执行')).data.answer,/已核实.*导入已取消/)
    assert.deepEqual(calls,[[job.id,'QUEUED',1]])
    assert.equal(await send('确认执行'),null)
})

test('file selection only continues a displayed choice from the current data workflow',()=>{
    const previous={nativeFlow:'dataset',nativeContinuation:7,replyChoices:[{value:'#9123456789012345678'}]}
    assert.ok(isBoundImportResponse(previous,'#9123456789012345678'))
    assert.ok(!isBoundImportResponse(previous,'#13'))
    assert.ok(!isBoundImportResponse({...previous,nativeFlow:'video'},'#9123456789012345678'))
    assert.ok(!isBoundImportResponse(previous,'确认执行'))
    assert.ok(isBoundImportResponse({...previous,pendingImportCancellation:true},'确认执行'))
})

test('spoken filenames and ordinals resolve only against the displayed import choices',()=>{
    const previous={nativeFlow:'dataset',nativeContinuation:8,importChoiceNames:['day.zip','night.zip','day.zip'],
        replyChoices:[{label:'day.zip（选项 1）',value:'#92'},{label:'night.zip',value:'#43'},{label:'day.zip（选项 3）',value:'#70'}]}
    assert.deepEqual(selectListedImport(previous,'选第二个'),{value:'#43'})
    assert.deepEqual(selectListedImport(previous,'night.zip'),{value:'#43'})
    assert.match(selectListedImport(previous,'day.zip').prompt,/同名/)
    assert.match(selectListedImport(previous,'第20项').prompt,/没有/)
    assert.equal(selectListedImport(previous,'不要取消第二个'),null)
    assert.equal(selectListedImport({...previous,nativeFlow:'video'},'选第二个'),null)
})
