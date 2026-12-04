import test from 'node:test'
import assert from 'node:assert/strict'
import { categoryNameStep as step } from '../src/utils/assistantCategoryName.mjs'
test('a complete affirmative request opens one name prompt; hypotheticals do not',()=>{
    assert.equal(step('帮我建一个算法分类。',false,{kind:'workflow'}).ask,true)
    for(const text of ['能否建一个算法分类？','不要创建算法分类','请在夜巡下创建一个子分类','如果创建一个算法分类'])
        assert.equal(step(text,false,{kind:'ask_category_name'}),null)
})
test('only an immediate model-classified literal name may complete the original create',()=>{
    assert.equal(step('就叫「夜巡」',true,{categoryName:'夜巡'}).question,'创建算法分类「夜巡」')
    assert.equal(step('夜巡',false,{categoryName:'夜巡'}),null)
    assert.equal(step('列出今天的告警',true,{kind:'query'}),null)
    for(const text of ['如果叫夜巡','先别创建夜巡','名字叫夜巡，然后删除它'])
        assert.equal(step(text,true,{categoryName:'夜巡'}).question,undefined)
    assert.equal(step('别建了',true,{categoryName:'别建了'}).answer,'已取消创建算法分类。')
})

import { datasetCreationStep } from '../src/utils/assistantCategoryName.mjs'
test('dataset creation requires a literal name and an explicit annotation type before writing',()=>{
    const asked=datasetCreationStep('帮我建个数据集',null,{kind:'ask_dataset_name'})
    assert.equal(asked.pendingField,'dataset_name')
    assert.equal(datasetCreationStep('取消',asked,{}).question,undefined)
    assert.equal(datasetCreationStep('若可以就叫夜巡',asked,{datasetName:'夜巡'}).pendingField,'dataset_name')
    const typed=datasetCreationStep('就叫夜巡',asked,{datasetName:'夜巡'})
    assert.equal(typed.question,undefined)
    assert.equal(typed.replyChoices.length,4)
    assert.equal(datasetCreationStep('换个话题',typed,{}),null)
    assert.equal(datasetCreationStep('图像分类',typed,{}).question,'创建图像分类数据集「夜巡」')
})

test('an explicitly chosen type survives naming and never creates on cancellation',()=>{
    const pending=datasetCreationStep('建一个语义分割数据集',null,{kind:'ask_dataset_name',annotationType:'语义分割'})
    assert.match(pending.answer,/语义分割/)
    assert.equal(datasetCreationStep('请新建一个语义分割数据集',null,{kind:'ask_dataset_name'}).annotationType,'语义分割')
    assert.equal(datasetCreationStep('取消',pending,{}).question,undefined)
    assert.equal(datasetCreationStep('就叫夜间道路',pending,{datasetName:'夜间道路'}).question,'创建语义分割数据集「夜间道路」')
})

test('only an unambiguous literal user name may be offered as a prior dataset name',async()=>{
    const {previousDatasetCandidate}=await import('../src/utils/assistantCategoryName.mjs')
    assert.equal(previousDatasetCandidate('假设名称叫「车间演示」'), '车间演示')
    for (const input of [undefined,'名字还没确定','用「甲」或“乙”','名称叫「甲/乙」'])
        assert.equal(previousDatasetCandidate(input),undefined)
})

import { answerWhileNaming, namingContext } from '../src/utils/assistantCategoryName.mjs'
test('a capability detour preserves only the name field and selected type, requiring an explicit resume',()=>{
    const prior={pendingField:'dataset_name',annotationType:'语义分割',unrelatedId:'hidden'}
    const reply=answerWhileNaming(prior,'我能查设备。')
    assert.equal(reply.unrelatedId,undefined)
    assert.equal(namingContext(reply,'列出在线设备'),undefined)
    assert.equal(namingContext(reply,'夜巡'),undefined)
    assert.deepEqual(datasetCreationStep('就叫夜巡',namingContext(reply,'就叫夜巡'),{datasetName:'夜巡'}),{question:'创建语义分割数据集「夜巡」'})
    assert.deepEqual(datasetCreationStep('取消',namingContext(reply,'取消'),{}),{answer:'已取消创建数据集。'})
    const category=answerWhileNaming({pendingField:'category_name'},'我能看告警。')
    assert.equal(step('就叫夜巡',namingContext(category,'就叫夜巡')?.pendingField==='category_name',{categoryName:'夜巡'}).question,'创建算法分类「夜巡」')
    assert.deepEqual(answerWhileNaming(undefined,'你好'),{answer:'你好',tools:[]})
})
