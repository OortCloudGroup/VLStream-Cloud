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

test('auto-review needs confirmation of the original target and unchanged provider settings',async()=>{
    const {rows,run,api}=fixture()
    rows.push({id:originalId,name:'夜巡'})
    let c={algorithmId:originalId,enabled:false,providerId:'42',maxRetries:2,decisionThreshold:'0.8',failureStrategy:'MANUAL_REVIEW',imageMode:'FULL',promptTemplate:'原提示'}
    let writes=0,usable=true
    api.getAlgorithmLlmReviewConfig=async()=>({data:{...c}})
    api.getLlmProviders=async()=>({data:[{id:'42',name:'original',modelName:'vision',enabled:usable,apiKeyConfigured:true}]})
    api.toggleAlgorithmLlmReviewConfig=async(id,enabled,expected,model)=>{assert.equal(id,originalId);assert.equal(expected.enabled,c.enabled);assert.equal(model,'vision');writes++;c={...c,enabled}}
    const ask=async q=>(await run({question:q,conversationId:'one',resume:true},{allowed:()=>true,current:()=>true,lastAlgorithmId:()=>originalId})).data.answer
    assert.match(await ask('开启它的自动复核'),/费用/)
    c.maxRetries=4
    assert.match(await ask('确认开启'),/费用/)
    assert.equal(writes,0)
    assert.match(await ask('确认开启'),/已开启/)
    assert.equal(c.maxRetries,4)
    assert.match(await ask('关闭算法「夜巡」的自动复核'),/不会取消/)
    await ask('取消')
    assert.equal(writes,1)
    c.enabled=false;usable=false
    assert.match(await ask('开启它的自动复核'),/不可用/)
    assert.equal(writes,1)
})

test('reads scoped review settings, preserves large IDs and never submits inference',async()=>{
    const {api,run,rows,writes}=fixture()
    rows.push({id:originalId,name:'夜巡'})
    let config={algorithmId:originalId,enabled:false,providerId:'9007199254740993',decisionThreshold:0.8,maxRetries:2}
    api.getAlgorithmLlmReviewConfig=async id=>{assert.equal(id,originalId);return {data:config}}
    api.getLlmProviders=async()=>({data:[{id:config.providerId,modelName:'vision',enabled:true,systemProvider:true,authorized:true,apiKeyConfigured:true}]})
    const ask=async(q,ref)=>(await run({question:q,conversationId:'one',resume:true},{allowed:()=>true,current:()=>true,lastAlgorithmId:()=>ref})).data
    assert.match((await ask('它开了自动复核吗？')).answer,/完整名称/)
    assert.match((await ask('查看算法「夜巡」的视觉复核配置')).answer,/租户默认值/)
    const previous=await ask('查看算法夜巡')
    assert.match((await ask('它开了自动复核吗？',previous.algorithmRef)).answer,/关闭.*默认值[\s\S]*vision/)
    config={...config,algorithmId:'22'}
    assert.match((await ask('查看算法夜巡的自动复核配置')).answer,/未能核对/)
    assert.deepEqual(writes,[])
})

test('removing the cover never deletes the algorithm, including with quoted names and after another edit',async()=>{
    const {ask,rows,writes}=fixture()
    rows.push({id:originalId,name:'夜巡',imageUrl:'old'})
    assert.match(await ask('删除算法「夜巡」的封面'),/算法会保留/)
    rows[0].imageUrl='new'
    assert.match(await ask('确认保存'),/请回复/)
    assert.deepEqual(writes,[])
    assert.match(await ask('确认保存'),/恢复默认封面/)
    assert.equal(rows[0].imageUrl,'')
    assert.match(await ask('删除算法「夜巡」的封面和配置'),/没有修改/)
    assert.match(await ask('删除算法「夜巡」的训练记录'),/没有删除算法/)
    assert.deepEqual(writes,['update'])
})

test('file selection is local until save and only the current algorithm can receive the cover',async()=>{
    const {run,api,rows,writes}=fixture()
    rows.push({id:originalId,name:'夜巡',imageUrl:'old'})
    let file,changeDuringUpload=false
    const ask=async question=>(await run({question,conversationId:'one',resume:true},
        {allowed:()=>true,current:()=>true,coverFile:()=>file})).data
    api.uploadAlgorithmCover=async(id,actual)=>{assert.equal(id,originalId);assert.equal(actual,file);writes.push('upload')
        if(changeDuringUpload) rows[0].imageUrl='another'
        return {data:{imageUrl:'minio://test/image'}}}
    for(const op of ['取消','保存','并发']) {
        assert.equal((await ask('更换算法「夜巡」的封面')).chooseAlgorithmCover,true)
        file={size:6*1024*1024,type:'image/png'}
        assert.equal((await ask('使用所选封面')).chooseAlgorithmCover,true)
        file={size:64,type:'image/png'}
        assert.match((await ask('使用所选封面')).answer,/确认保存/)
        if(op==='取消'){await ask('取消');assert.deepEqual(writes,[]);continue}
        changeDuringUpload=op==='并发'
        const result=await ask('确认保存')
        assert.match(result.answer,changeDuringUpload?/未绑定/:/已更换/)
    }
    assert.deepEqual(writes,['upload','update','upload'])
    assert.equal(rows[0].imageUrl,'another')
})

test('a stale ordinal cannot rename the remaining namesake after the chosen algorithm disappears',async()=>{
    const {rows,writes,ask}=fixture()
    rows.push({id:'101',name:'巡检',repositoryId:'8'},{id:'102',name:'巡检',repositoryId:'9'})
    const prompt=await ask('将算法巡检改名为夜巡')
    assert.match(prompt,/巡检 · 一号库 \(#101\)/)
    assert.match(prompt,/巡检 · 二号库 \(#102\)/)
    rows.shift()
    assert.match(await ask('第1项'),/重新选择/)
    assert.deepEqual(writes,[])
    assert.equal(rows[0].name,'巡检')
    assert.match(await ask('#102'),/已更新/)
    assert.equal(rows[0].name,'夜巡')
})
