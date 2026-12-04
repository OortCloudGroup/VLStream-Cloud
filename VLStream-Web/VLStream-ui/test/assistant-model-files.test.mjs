import test from 'node:test'
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { createModelFilesFlow, startsModelFiles } from '../src/utils/assistantModelFiles.mjs'
import { createNativeRouter } from '../src/utils/assistantNativeRouter.mjs'
import { modelArtifactResponse } from '../src/utils/modelArtifactIntegrity.mjs'

const id = '2105232348458110978'
const bytes = new Blob(['abc'])
const sha256 = createHash('sha256').update('abc').digest('hex')
const stored = { id, version: 1, modelName: '../带路径的名称', modelPath: '/models/best.pt' }
function fixture(overrides = {}) {
    const reads = [], downloads = []
    let identity = 1
    const api = {
        getModelById: async () => ({ data: { ...stored } }),
        readModelArtifact: async (key, type) => {
            reads.push([key, type])
            return { blob: bytes, size: 3, sha256 }
        },
        hashArtifact: async blob => createHash('sha256').update(Buffer.from(await blob.arrayBuffer())).digest('hex'),
        download: async (blob, filename) => downloads.push([blob, filename]),
        captureComputeIdentity: () => {
            const original = identity
            return { assertCurrent: () => { if (original !== identity) throw Error('changed identity') } }
        },
        ...overrides
    }
    const ctx = { current: () => true, importedModelId: () => id, allowed: path => path === '/algorithm-model' }
    const run = createModelFilesFlow(async () => api)
    const ask = async (question, body = {}) => (await run({ question, conversationId: 'current', ...body }, ctx))?.data.answer
    return { ask, run, reads, downloads, ctx, api, change: () => identity++ }
}

for (const [question, reads, expected] of [
    ['不要下载 PT', 0, /已取消/], ['PT 能下载吗？', 0, /需要实际办理时/], ['只校验 PT', 1, /已核对/]
]) {
    test('native router does not inherit an earlier download for a follow-up: ' + question, async () => {
        const f = fixture()
        const native = createNativeRouter([{ id:'model-files', starts:startsModelFiles, run:f.run }])
        const body = { conversationId:'conversation', question:'下载模型 #' + id }
        const first = await native(body, null, f.ctx)
        assert.match(first.data.answer, /一至两份/)
        const next = await native({ ...body, question }, first.data, f.ctx)
        assert.match(next.data.answer, expected)
        assert.equal(f.reads.length, reads)
        assert.deepEqual(f.downloads, [])
    })
}

test('recognizes explicit model file actions, without treating negation, training or capability questions as downloads', () => {
    for (const text of ['下载刚导入模型的 PT 和类别文件', '校验模型 #34 的类别文件', '仅校验模型 #34 的类别文件，不要下载', '校验模型「多租户外部分类PT验收1204」V1 的类别文件，不要下载']) {
        assert.equal(startsModelFiles(text), true, text)
    }
    for (const text of ['不要验证模型文件', '不要下载模型文件', '可以下载模型文件吗？', '能不能帮我下载模型文件', '验证训练产物，训练任务 #34 的 PT', '核对模型版本']) {
        assert.equal(startsModelFiles(text), false, text)
    }
})

test('uses the verified imported ID, checks both actual byte streams and uses ID-only download names', async () => {
    const f = fixture()
    const answer = await f.ask('下载刚导入模型的 PT 和类别文件', { requestId: 'r' })
    assert.match(answer, /版本 V1/)
    assert.ok(!answer.includes(id))
    assert.ok(answer.includes(sha256))
    assert.match(answer, /计入下载次数/)
    assert.deepEqual(f.reads, [[id, 'pt'], [id, 'classes']])
    assert.deepEqual(f.downloads.map(([, name]) => name), [id + '-best.pt', id + '-data.yaml'])
    assert.equal(await f.ask('下载刚导入模型的 PT 和类别文件', { requestId: 'r' }), answer)
    assert.equal(f.downloads.length, 2)
})

test('checks without saving and chooses the explicit model over the previous imported one', async () => {
    const f = fixture()
    f.ctx.importedModelId = () => '99'
    const answer = await f.ask('只校验刚导入模型 #' + id + ' 的类别文件，不要下载')
    assert.ok(answer.includes(sha256))
    assert.deepEqual(f.reads, [[id, 'classes']])
    assert.deepEqual(f.downloads, [])
})

test('name lookup checks every page, binds the selected version and reads real bytes only after selection',async()=>{
    const name='夜巡', pages=[], other='2105232348458110979'
    const f=fixture({getModelPage:async q=>{
        pages.push(q.current);assert.equal(q.modelName,name)
        return {data:{total:2,records:[{modelName:name,id:q.current===1?id:other,version:q.current}]}}
    },getModelById:async key=>({data:{...stored,id:key,modelName:name,version:2}})})
    const menu=await f.ask('校验模型「夜巡」的 OM 文件')
    assert.match(menu,/夜巡 · V1/);assert.deepEqual(pages,[1,2]);assert.deepEqual(f.reads,[])
    assert.match(await f.ask('选第二个',{resume:true}),/已核对 3 字节/)
    assert.deepEqual(f.reads,[[other,'om']]);assert.deepEqual(f.downloads,[])
})

test('renamed objects and mismatching requested versions cannot trigger a named download',async()=>{
    const f=fixture({getModelPage:async()=>({data:{total:1,records:[{id,modelName:'夜巡',version:1}]}})})
    assert.match(await f.ask('下载模型「夜巡」版本 V2 的 PT'),/没有找到/)
    assert.match(await f.ask('下载模型「夜巡」V2 的 PT'),/没有找到/)
    assert.match(await f.ask('下载模型「夜巡」V1 和 V2 的 PT'),/指定一个有效/)
    assert.match(await f.ask('下载模型「夜巡」的 PT'),/名称已经变化/)
    assert.deepEqual(f.reads,[]);assert.deepEqual(f.downloads,[])
})

test('request replay includes the quoted model name',async()=>{
    const f=fixture({getModelPage:async()=>({data:{total:1,records:[stored]}})})
    const req={requestId:'same-request'}
    assert.match(await f.ask('校验模型「'+stored.modelName+'」的 PT',req),/已核对/)
    assert.match(await f.ask('校验模型「另一个模型」的 PT',req),/已经使用/)
    assert.equal(f.reads.length,1)
})

test('clarifies object and format, never guesses after conflicting or unsafe IDs, and does not carry drafts to other users', async () => {
    const f = fixture()
    assert.match(await f.ask('下载模型'), /提供一个/)
    assert.match(await f.ask('#' + id, { resume: true }), /一至两份/)
    assert.ok((await f.ask('类别文件', { resume: true })).includes(sha256))
    assert.match(await f.ask('下载刚导入模型 #1 和 #2 的 PT'), /提供一个/)
    assert.match(await f.ask('下载刚导入模型 #12345678901234567890 的 PT'), /提供一个/)
    f.change()
    assert.equal(await f.ask('#' + id, { resume: true }), undefined)
    assert.equal(f.downloads.length, 1)
})

test('missing server digest, HTTP errors, file length mismatch and wrong content digest block both browser downloads', async () => {
    for (const failure of [new Error('HTTP 503'), {blob:bytes,size:3}, {blob:bytes, size:2,sha256},
        {blob:bytes, size:3, sha256:'b'.repeat(64)}]) {
        const f = fixture({ readModelArtifact: async (_id, type) => {
            if (type === 'pt') return { blob:bytes, size:3, sha256 }
            if (failure instanceof Error) throw failure
            return failure
        } })
        assert.match(await f.ask('下载刚导入模型的 PT 和类别文件'), /未全部通过/)
        assert.deepEqual(f.downloads, [])
    }
    assert.equal(modelArtifactResponse(bytes, new Headers({'X-Model-SHA256':sha256,'Content-Length':'3'}), 403), bytes)
})

test('requires current permission and rechecks version, model storage and identity before handing bytes to the browser', async () => {
    const f = fixture()
    f.ctx.allowed = () => false
    assert.match(await f.ask('下载刚导入模型的 PT'), /无法读取/)
    assert.deepEqual(f.reads, [])
    f.ctx.allowed = () => true
    assert.match(await f.ask('下载模型 #' + id + ' 版本 V2 的 PT'), /与指定版本不符/)
    assert.deepEqual(f.reads, [])
    let count = 0
    f.api.getModelById = async () => ({ data: { ...stored, modelPath: ++count === 1 ? 'first' : 'second' } })
    assert.match(await f.ask('下载刚导入模型的 PT'), /已变化/)
    assert.deepEqual(f.downloads, [])
    f.api.readModelArtifact = async () => { f.change(); return { blob: bytes, size: 3, sha256 } }
    await assert.rejects(f.ask('下载刚导入模型的 PT'), /identity/)
    assert.deepEqual(f.downloads, [])
})

test('version replies refer to the displayed version, even when the list is sorted newest first',async()=>{
    const other='2105232348458110979', name='夜巡'
    const f=fixture({getModelPage:async()=>({data:{total:2,records:[{id:other,modelName:name,version:2},{id,modelName:name,version:1}]}}),
        getModelById:async key=>({data:{...stored,id:key,modelName:name,version:1}})})
    await f.ask('校验模型「夜巡」的 PT 文件')
    assert.match(await f.ask('选 V3',{resume:true}),/请选择列表中的版本/)
    assert.deepEqual(f.reads,[])
    assert.match(await f.ask('选 V1',{resume:true}),/已核对 3 字节/)
    assert.deepEqual(f.reads,[[id,'pt']])
})

test('latest and earliest use numeric version within the offered records; a tied version still needs selection',async()=>{
    const name='夜巡', other='2105232348458110979', third='2105232348458110980'
    const records=[{id,modelName:name,version:2},{id:other,modelName:name,version:10}]
    const f=fixture({getModelPage:async()=>({data:{total:records.length,records}}),
        getModelById:async key=>({data:{...stored,...records.find(r=>r.id===key)}})})
    const start=()=>f.ask('校验模型「夜巡」的 PT 文件')
    await start()
    assert.match(await f.ask('不要用最新的',{resume:true}),/请选择/)
    assert.deepEqual(f.reads,[])
    assert.match(await f.ask('用最新的那个版本',{resume:true}),/版本 V10/)
    await start()
    assert.match(await f.ask('最早的一版',{resume:true}),/版本 V2/)
    records.push({id:third,modelName:name,version:10})
    await start()
    assert.match(await f.ask('最新版',{resume:true}),/多条记录/)
    assert.deepEqual(f.reads,[[other,'pt'],[id,'pt']])
})
