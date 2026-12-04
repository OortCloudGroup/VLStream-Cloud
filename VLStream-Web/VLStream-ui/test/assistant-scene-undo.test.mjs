import assert from 'node:assert/strict'
import test from 'node:test'
import {createSceneUndo, startsSceneUndo} from '../src/utils/assistantSceneUndo.mjs'

function fixture() {
    const calls=[],events=[]
    let revision=8,identity=true,allowed=true
    const api={getVideoSquareScene:async()=>({data:{revision,scene:{undoCount:1,title:'测试'}}}),
        undoVideoSquareScene:async(mode,body)=>{
            calls.push([mode,body.revision])
            if(revision!==body.revision)throw Error('版本变化')
            return {data:{revision:++revision,scene:{title:'原版'}}}
        }}
    const run=createSceneUndo(async()=>api,()=>null,mode=>events.push(mode))
    const ask=(question,conversationId='one')=>run({question,conversationId,resume:true},
        {current:()=>true,allowed:()=>allowed,identityCurrent:()=>identity})
    return {ask,calls,events,edit:()=>revision++,switchUser:()=>identity=false,revoke:()=>allowed=false}
}
test('undo asks for view, then the exact consent, consuming it once',async()=>{
    const {ask,calls,events}=fixture()
    assert.match((await ask('撤销刚才的场景修改')).data.answer,/哪个个人视图/)
    assert.match((await ask('时序图')).data.answer,/v8/)
    await ask('确认')
    assert.equal(calls.length,0)
    assert.match((await ask('确认回退')).data.answer,/原版.*v9/)
    assert.deepEqual(calls,[['topology',8]])
    assert.deepEqual(events,['topology'])
    assert.equal(await ask('确认回退'),null)
})
test('original server revision is kept even after another edit',async()=>{
    assert.equal(startsSceneUndo('撤销刚才的 BIM 场景修改'),true)
    assert.match((await fixture().ask('撤销刚才的 BIM 场景修改')).data.answer,/BIM.*v8/)
    const f=fixture();await f.ask('回退BIM视图');f.edit()
    await assert.rejects(f.ask('确认回退'),/版本变化/)
    assert.deepEqual(f.calls,[['bim',8]])
    assert.deepEqual(f.events,[])
})
test('preview cannot move between conversations or survive permission or account changes',async()=>{
    for(const change of ['switchUser','revoke','conversation']){
        const f=fixture();await f.ask('回退BIM视图')
        if(change!=='conversation')f[change]()
        await f.ask('确认回退',change==='conversation'?'other':'one')
        assert.deepEqual(f.calls,[])
    }
    for(const q of ['怎么撤销场景修改？','不要回退BIM视图','回退BIM视图并删除设备'])assert.equal(startsSceneUndo(q),false)
})
