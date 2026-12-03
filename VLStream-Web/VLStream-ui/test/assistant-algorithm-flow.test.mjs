import test from 'node:test'
import assert from 'node:assert/strict'
import { createAssistantAlgorithmFlow, startsAlgorithmFlow } from '../src/utils/assistantAlgorithmFlow.mjs'

const originalId='2127973114791972866'
function fixture() {
    const rows=[],writes=[]
    const categories=[{id:'8',name:'一号库',status:1},{id:'9',name:'二号库',status:1}]
    const api={
        getAlgorithmCatalogCategories:async()=>({data:categories}),
        getAlgorithmCatalogPage:async({keyword})=>({data:{records:rows.filter(r=>r.name.includes(keyword)),total:rows.filter(r=>r.name.includes(keyword)).length}}),
        getAlgorithmById:async id=>({data:rows.find(r=>r.id===id)}),
        createAlgorithm:async fields=>{writes.push('create'); rows.push({...fields,id:originalId})},
        updateAlgorithm:async(id,fields)=>{writes.push('update');Object.assign(rows.find(r=>r.id===id),fields)},
        deleteAlgorithm:async id=>{writes.push('delete');rows.splice(rows.findIndex(r=>r.id===id),1)},
        generateAlgorithmDraft:async()=>{writes.push('generate');return {data:{description:'测试草稿',imageMimeType:'image/png',imageBase64:'aQ=='}}},
    }
    const run=createAssistantAlgorithmFlow(async()=>api)
    const ask=async(question,extra={})=>(await run({question,conversationId:'one',resume:true,...extra},{current:()=>true,allowed:()=>true})).data.answer
    return {rows,writes,ask,run,api}
}

test('semantic segmentation is created with its own backend category, including when the type follows the name',async()=>{
    for (const question of ['在「二号库」创建语义分割算法「路缘」','在「二号库」创建算法「路缘」，类型为语义分割']) {
        const {rows,ask}=fixture()
        assert.match(await ask(question),/已创建/)
        assert.equal(rows[0].category,'semanticSeg')
    }
})

test('ordinary creation, edit and move use exact native IDs and sparse updates',async()=>{
    const {rows,writes,ask}=fixture()
    assert.match(await ask('新建算法夜巡告警'),/请选择目标算法库/)
    assert.match(await ask('第1项'),/哪种类型/)
    assert.match(await ask('目标检测'),new RegExp(originalId))
    assert.match(await ask('修改算法夜巡告警'),/哪一项/)
    assert.match(await ask('描述'),/新描述/)
    await ask('仅占道时告警')
    assert.match(await ask('将算法夜巡告警移动到二号库'),/算法库 #9/)
    assert.match(await ask('查看算法#'+originalId),/仅占道时告警/)
    assert.equal(rows[0].category,'detect')
    assert.deepEqual(writes,['create','update','update'])
})

test('a fully specified request creates the algorithm without asking again',async()=>{
    const {ask,rows}=fixture()
    assert.match(await ask('在「二号库」创建一个旋转目标检测算法「路况识别」'),/已创建/)
    assert.equal(rows[0].name,'路况识别')
    assert.equal(rows[0].repositoryId,'9')
    assert.equal(rows[0].category,'obb')
})

test('delete consent is rebound after a target change and cannot carry into another conversation',async()=>{
    const {rows,writes,ask,run}=fixture()
    rows.push({id:originalId,repositoryId:'8',name:'夜巡告警',category:'detect'})
    assert.match(await ask('删除算法夜巡告警'),/确认删除/)
    rows[0].name='晚班告警'
    assert.match(await ask('确认删除'),/晚班告警/)
    assert.deepEqual(writes,[])
    assert.equal(await run({question:'确认删除',conversationId:'other',resume:true},{current:()=>true,allowed:()=>true}),null)
    await ask('删除算法#'+originalId)
    assert.match(await ask('确认删除'),/已从目录移除/)
    assert.deepEqual(writes,['delete'])
})

test('draft generation requires a separately confirmed external call and local save',async()=>{
    const {ask,writes}=fixture()
    await ask('生成算法草稿「路况识别」')
    await ask('#8')
    assert.match(await ask('图像分类'),/可能计费/)
    assert.deepEqual(writes,[])
    assert.match(await ask('取消'),/已取消/)
    await ask('生成算法草稿「路况识别」')
    await ask('#8')
    await ask('图像分类')
    assert.match(await ask('确认生成'),/保存草稿/)
    assert.deepEqual(writes,['generate'])
    assert.match(await ask('取消'),/已取消/)
    assert.deepEqual(writes,['generate'])
})

test('reserves native management only for relevant commands',()=>{
    for(const q of ['查看算法数量','创建算法分类「夜巡」','删除算法库','创建算法训练任务','创建算法「火灾」需要什么？'])
        assert.equal(startsAlgorithmFlow(q),false)
})
