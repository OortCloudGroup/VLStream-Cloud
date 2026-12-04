import test from 'node:test'
import assert from 'node:assert/strict'
import {createFrameExtraction,startsFrameExtraction,continuesFrameExtraction} from '../src/utils/assistantFrameExtraction.mjs'

const project = {id:'2123456789012345678',annotationName:'切图试验'}
const video = {id:'2123456789012345679',imageName:'片段.mp4',mediaType:'video'}
const job = {id:'2123456789012345680',datasetId:project.id,filename:video.imageName,sourceName:'video:'+video.id,
    jobState:'QUEUED',importType:'video-frames'}
const request = '为数据集「切图试验」的视频「片段.mp4」抽帧，0 到 3 秒，每 1 秒，最多 3 张'
function fixture(extra={}) {
    const writes=[]
    const api={
        getDataProject:async()=>project,listDataProjects:async()=>({total:1,records:[project]}),
        getDataSample:async()=>video,listDataSamples:async()=>({total:1,records:[video]}),
        extractVideoFrames:async params=>{writes.push(params); return job},
        getDatasetUpload:async()=>({job}),getVideoFrameOrigins:async()=>[],...extra,
    }
    const flow=createFrameExtraction(async()=>api)
    return {writes,send:(question,allowed=true,conversationId='thread')=>flow({question,conversationId,resume:!startsFrameExtraction(question)},
        {current:()=>true,allowed:()=>allowed})}
}

test('a fully specified extraction binds project, video and seconds and submits once after confirmation',async()=>{
    const {send,writes}=fixture()
    assert.match((await send(request)).data.answer,/最多 3 张/)
    assert.equal(writes.length,0)
    assert.match((await send('确认执行')).data.answer,/排队中/)
    await send('确认执行')
    assert.deepEqual(writes,[{datasetId:project.id,videoId:video.id,startSeconds:0,endSeconds:3,intervalSeconds:1,maxFrames:3}])
})
test('guides incomplete requests, validates limits and retains full precision IDs',async()=>{
    const {send,writes}=fixture()
    assert.match((await send('视频切图')).data.answer,/哪个数据集/)
    assert.match((await send('#'+project.id)).data.answer,/完整文件名/)
    assert.match((await send('#'+video.id)).data.answer,/切图范围/)
    assert.match((await send('全片，每 0 秒，最多 1001 张')).data.answer,/0.1 至 3600/)
    assert.match((await send('全片，每 0.5 秒')).data.answer,/每 0.5 秒/)
    await send('确认执行')
    assert.equal(writes[0].endSeconds,null)
    assert.equal(writes[0].maxFrames,100)
})
test('never submits after identity or permission change, ambiguity, or renamed video',async()=>{
    const a=fixture()
    await a.send(request)
    assert.equal(await a.send('确认执行',true,'other'),null)
    await a.send(request)
    assert.match((await a.send('确认执行',false)).data.answer,/没有.*权限/)
    assert.equal(a.writes.length,0)
    const b=fixture({getDataSample:async()=>({...video,imageName:'已改名'})})
    await b.send(request)
    assert.match((await b.send('确认执行')).data.answer,/重新选择/)
    assert.equal(b.writes.length,0)
    const c=fixture({listDataSamples:async()=>({total:2,records:[video,{...video,id:'91'}]})})
    assert.match((await c.send(request)).data.answer,/请选择/)
})
test('reads a completed frame job and validates the decoded source timestamp',async()=>{
    const row={id:'2123456789012345681',videoId:video.id,timestampMs:'735'}
    const {send}=fixture({getDatasetUpload:async()=>({job:{...job,jobState:'COMPLETED',
        importedFiles:1,skippedFiles:0,failedFiles:0,resultJson:JSON.stringify([row])}}),
        getVideoFrameOrigins:async(p,s)=>{assert.equal(p,project.id); assert.equal(s,row.id); return [{videoId:video.id,sampleId:s,timestampMs:735}]}})
    assert.match((await send('查看视频切图进度 #'+job.id)).data.answer,/新增 1 张.*\n.*0\.735 秒/)
    const foreign=fixture({getDatasetUpload:async()=>({job:{...job,importType:'local'}})})
    await assert.rejects(()=>foreign.send('查看视频切图结果 #'+job.id),/匹配的任务/)
})
test('corrects an invalid initial interval and accepts revisions before confirmation',async()=>{
    const {send,writes}=fixture()
    assert.match((await send(request.replace('每 1 秒','每 0 秒'))).data.answer,/0.1 至 3600/)
    assert.match((await send('0 到 3 秒，每 1 秒')).data.answer,/切图预览/)
    assert.match((await send('改成每 0.5 秒')).data.answer,/每 0.5 秒/)
    assert.equal(writes.length,0)
    await send('确认执行')
    assert.equal(writes[0].intervalSeconds,0.5)
})
test('looks up scoped history after a lost response and does not submit again',async()=>{
    let submissions=0
    const {send}=fixture({extractVideoFrames:async()=>{submissions++; throw Error('network')},
        listDatasetImports:async id=>{assert.equal(id,project.id); return [job,{...job,id:'87',datasetId:'999',filename:'其他项目.mp4'}]}})
    await send(request)
    assert.match((await send('确认执行')).data.answer,/尚未核实/)
    const list=(await send('确认执行')).data.answer
    assert.match(list,new RegExp(job.id))
    assert.doesNotMatch(list,/其他项目/)
    await send('查看视频切图记录')
    assert.match((await send('#'+project.id)).data.answer,new RegExp(job.id))
    assert.match((await send('#'+job.id)).data.answer,/排队中/)
    assert.equal(submissions,1)
})
test('negative and informational prompts cannot start a frame extraction',()=>{
    for(const q of ['如何对视频切图？','不要对视频抽帧','创建数据集「视频切图」','抽帧然后删除原视频'])
        assert.equal(startsFrameExtraction(q),false)
})

test('spoken progress follows the submitted job, and a new conversation must choose its own record',async()=>{
    const {createNativeRouter}=await import('../src/utils/assistantNativeRouter.mjs')
    let writes=0,last,reads=[],listed=0
    const other={...job,id:'98765',filename:'另一段.mp4'}
    const dispatch=createNativeRouter([{id:'frames',starts:startsFrameExtraction,continues:continuesFrameExtraction,
        run:createFrameExtraction(async()=>({
            listDataProjects:async()=>({total:1,records:[project]}),getDataProject:async()=>project,
            listDataSamples:async()=>({total:1,records:[video]}),getDataSample:async()=>video,
            extractVideoFrames:async()=>{writes++;return job},
            getDatasetUpload:async id=>{reads.push(id);return {job:id===job.id?job:other}},
            listDatasetImports:async()=>++listed===1?[other,job]:[job,other]
        }))}])
    const ask=async(question,conversationId='A')=>{
        last=(await dispatch({question,conversationId},last,{allowed:()=>true,current:()=>true})).data
        return last.answer
    }
    await ask(request);await ask('确认执行')
    assert.match(await ask('上次切图完成了吗？'),/片段.mp4.*排队中/)
    assert.deepEqual(reads,[job.id,job.id]);assert.equal(writes,1)
    assert.match(await ask('上次切图完成了吗？','B'),/数据集准确名称/)
    assert.match(await ask(project.annotationName,'B'),/1. 另一段.mp4/)
    assert.match(await ask('第三个','B'),/本页|当前列表/)
    assert.match(await ask('第一个','B'),/另一段.mp4.*排队中/)
    assert.match(await ask('看看刚才的切图结果','B'),/另一段.mp4/)
    assert.equal(listed,1);assert.equal(writes,1)
})

test('spoken dataset and video choices stay bound to the displayed records and require confirmation',async()=>{
    const selected=[]
    const {send,writes}=fixture({getDataProject:async id=>{selected.push(id);return project},
        getDataSample:async(p,id)=>{selected.push(id);return video}})
    assert.match((await send('视频切图')).data.answer,/1\. 切图试验/)
    assert.match((await send('第二个')).data.answer,/1\. 切图试验/)
    assert.equal(selected.length,0)
    assert.match((await send('第一个')).data.answer,/1\. 片段.mp4/)
    assert.match((await send('选择第一项')).data.answer,/切图范围/)
    assert.deepEqual(selected,[project.id,video.id])
    assert.match((await send('默认参数')).data.answer,/确认执行/)
    assert.equal(writes.length,0)
    const renamed=fixture({getDataProject:async()=>({...project,annotationName:'新的项目名'})})
    await renamed.send('视频切图')
    await assert.rejects(renamed.send('第一个'),/名称已变化/)
})
