import test from 'node:test'
import assert from 'node:assert/strict'
import { createNativeRouter } from '../src/utils/assistantNativeRouter.mjs'
import { createModelImportFlow, startsModelImport, modelImportReceiptText } from '../src/utils/assistantModelImport.mjs'

function conversation() {
    const router = createNativeRouter([{id:'model-import', starts:startsModelImport, run:createModelImportFlow()}])
    return async (question, previous, options = {}) => (await router(
        {question, conversationId:options.conversation || 'A'},
        previous,
        {current:() => true, allowed:path => options.allowed !== false && path === '/algorithm-model'},
    ))?.data
}

test('a direct request carries the user’s model name, type, target algorithm, version and file mode into the picker', async () => {
    const ask = conversation()
    const first = await ask('请把本地图像分类模型「夜巡分类V2」导入算法「夜巡」，版本 2，文件是 PT 和类别 YAML')
    assert.deepEqual(first.modelImport, {
        annotationType:'image_classification', name:'夜巡分类V2', algorithmName:'夜巡', version:'2', mode:'files',
    })
    const target = await ask('算法改为 #2123456789012345678', first)
    assert.deepEqual(target.modelImport, {
        annotationType:'image_classification', name:'夜巡分类V2', algorithmId:'2123456789012345678', version:'2', mode:'files',
    })
    const zip = await ask('用 ZIP，版本 3', target)
    assert.equal(zip.modelImport.mode, 'zip')
    assert.equal(zip.modelImport.version, '3')
    assert.equal(zip.modelImport.algorithmId, target.modelImport.algorithmId)
    assert.equal((await ask('取消本次导入', zip)).modelImport, undefined)
    assert.equal(await ask('版本 8', zip), undefined)
})

test('separately selecting PT and YAML refers to one import while splitting an operation over two algorithms does not', async () => {
    const ask = conversation()
    const result = await ask('导入本地分类模型，所属算法 #2105220271139991553，模型名「VLS助手外部模型QA1202原始分类」，版本 1，分别选择 PT 和类别 YAML 文件')
    assert.deepEqual(result.modelImport, {annotationType:'image_classification', algorithmId:'2105220271139991553',
        name:'VLS助手外部模型QA1202原始分类', version:'1', mode:'files'})
    assert.equal(startsModelImport('分别为两个算法导入已有模型'), false)
    assert.equal(startsModelImport('别上传 PT 和类别 YAML'), false)
})

test('an unrelated question, changed conversation, receipt or missing menu cannot resume upload collection', async () => {
    const ask = conversation()
    const start = await ask('导入已有模型')
    assert.deepEqual(start.modelImport, {})
    assert.equal(await ask('我有多少设备？', start), undefined)
    const other = await ask('导入已有模型')
    assert.equal(await ask('版本 2', other, {conversation:'B'}), undefined)
    const latest = await ask('导入已有模型')
    assert.equal(await ask('版本 3', {...latest, nativeContinuation:undefined}), undefined)
    const denied = await ask('导入已有模型', undefined, {allowed:false})
    assert.match(denied.answer, /无法访问/)
    assert.equal(denied.modelImport, undefined)
})

test('questions about imports, refusals, dataset upload, training and outward publishing are separate intents', () => {
    for (const text of ['拒绝导入这份 PT','把 PT 上传到设备','暂时没想导入模型','导入模型的步骤是什么',
        '校验刚导入的模型的 PT 和类别 YAML 文件','查询上次导入的模型','删除已导入的模型','将模型上传到开发广场','把 ZIP 导入数据集','导入并下发 PT 模型',
        '怎么把类别 YAML 和模型导入系统？','我只想了解「导入已有模型」']) assert.equal(startsModelImport(text), false, text)
    for (const text of ['导入已有模型','上传本地 PT 和类别文件','把图像分类模型「设备」导入算法「摄像机」']) {
        assert.equal(startsModelImport(text), true, text)
    }
})

test('noninteger requests are preserved for correction and imprecise IDs cannot produce a success receipt', async () => {
    const ask = conversation()
    const start = await ask('导入已有模型，版本 1.5，模型名称为夜巡')
    assert.equal(start.modelImport.version, '1.5')
    assert.equal(start.modelImport.name, '夜巡')
    const received = {id:'2123456789000000002', algorithmId:'2123456789000000001', name:'夜巡', version:2}
    assert.match(modelImportReceiptText(received), /V2.*2123456789000000002.*2123456789000000001/)
    for (const invalid of [null, {}, {...received, id:Number(received.id)}, {...received, algorithmId:0}, {...received, name:''}])
        assert.equal(modelImportReceiptText(invalid), '')
})
