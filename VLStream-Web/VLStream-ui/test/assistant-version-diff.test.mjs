import test from 'node:test'
import assert from 'node:assert/strict'
import {createAssistantDatasetFlows,startsDatasetFlow} from '../src/utils/assistantDatasetFlows.mjs'

const project = {id:'2123456789012345678',annotationName:'夜巡'}
const versions = [1,2].map(number => ({
    id:'212345678901234560'+number, annotationId:project.id, versionNumber:number, versionName:'阶段'+number,
}))
const result = {added:[{id:'19',name:'图三'}],removed:[],
    changed:[{id:'16',name:'图一',fields:['数据集划分','标注内容','标签','质量'],beforeSplit:'train',afterSplit:'val'}],
    labelsChanged:true,configurationChanged:true,before:{distribution:[{name:'门'}]},after:{distribution:[{name:'门'},{name:'车'}]}}

function fixture(diff=result) {
    const reads=[]
    const api={listDataProjects:async()=>({total:1,records:[project]}),getDataProject:async()=>project,
        listDataVersions:async()=>versions,
        compareDataVersion:async(...args)=>{reads.push(args); return diff},
    }
    const run=createAssistantDatasetFlows(async()=>api)
    return {reads,send:(question,allowed=true,conversationId='one')=>run({question,conversationId},allowed,()=>true)}
}

test('uses matching frozen IDs, reporting all dimensions of the original diff, including sample quality',async()=>{
    const {reads,send}=fixture()
    const {data}=await send('对比数据集「夜巡」的V1和V2')
    assert.deepEqual(reads,[[project.id,versions[0].id,versions[1].id]])
    for (const expected of ['新增 1','划分改变 1','标注内容改变 1','样本标签改变 1','类别配置已变更','标注类型与规则有变更',
        '新增类别名称：车','训练集 → 验证集','标注内容、标签、质量','图一','图三']) assert.ok(data.answer.includes(expected),expected)
})
test('resolves three-way comparison from the original business API including the current working set',async()=>{
    const {reads,send}=fixture()
    const {data}=await send('数据集「夜巡」的V1、V2和当前工作集有什么区别？')
    assert.deepEqual(reads,[[project.id,versions[0].id,versions[1].id],[project.id,versions[0].id,undefined],
        [project.id,versions[1].id,undefined]])
    assert.match(data.answer,/V2 → 当前工作集/)
})
test('requires two distinct authorized versions and can collect the second version across turns',async()=>{
    const {reads,send}=fixture()
    await send('查看数据集「夜巡」的版本差异')
    assert.match((await send('V1和#'+versions[0].id)).data.answer,/请指定两个/)
    assert.match((await send('V12和V1')).data.answer,/请指定两个/)
    assert.equal(reads.length,0)
    await send('V1')
    assert.match((await send('当前工作集')).data.answer,/V1 → 当前工作集/)
    await send('查看数据集「夜巡」的版本差异')
    assert.equal(await send('V1和V2',false),null)
    assert.equal(await send('V1和V2',true,'other'),null)
})
test('paginates every original member without refetching and rejects incomplete replies',async()=>{
    const added=Array.from({length:17},(_,i)=>({id:String(100+i),name:'成员'+i}))
    const {reads,send}=fixture({...result,added})
    const first=await send('比较数据集「夜巡」的V2和当前工作集')
    assert.match(first.data.answer,/12\/18/)
    assert.doesNotMatch(first.data.answer,/成员16/)
    assert.match((await send('下一页')).data.answer,/成员16/)
    assert.equal(reads.length,1)
    const incomplete=fixture({added:[],removed:[],changed:[]})
    await assert.rejects(()=>incomplete.send('比较数据集「夜巡」的V1和V2'),/未取得完整/)
})
test('comparison cannot take over unrelated model versions or compound destructive requests',()=>{
    for (const q of ['模型V1和V2有什么区别','删除V2然后查看版本差异','如果恢复到V1会和V2有什么不同']) assert.equal(startsDatasetFlow(q),false)
})
