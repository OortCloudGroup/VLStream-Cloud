import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import * as Vue from 'vue'
import {parse, compileScript} from 'vue/compiler-sfc'
import * as layout from '../src/utils/videoSquareLayout.mjs'
import {applyVideoPresentation} from '../src/utils/videoSquarePresentation.mjs'
const descriptor=parse(readFileSync(new URL('../src/views/VideoAggregation/VideoSquareRefactored.vue',import.meta.url),'utf8')).descriptor
const compiled=compileScript(descriptor,{id:'square-entry'})
const code=compiled.content.replace(/^import .*$/gm,'').replaceAll('import.meta.env','({})').replaceAll('import.meta.url',JSON.stringify(import.meta.url)).replace('export default','return')
function square(view='video',presentation='default',count=1,closed=false,configureWorkspace=true,extra={}) {
    const scope=Vue.effectScope(),calls=[]
    const deps=Object.fromEntries(Object.keys(compiled.imports).map(name=>[name,()=>{}]))
    Object.assign(deps,Vue,layout,{onMounted:()=>{},onUnmounted:()=>{},useRoute:()=>({query:{}}),applyVideoPresentation,
        readVideoSquarePreferences:()=>({view,presentation,layout:{count,variant:'grid'},closed}),saveVideoSquarePreferences:()=>{},
        useCustomAvailabilityClock:()=>Vue.ref(Date.now()),createVideoAddressResolver:()=>()=>Promise.resolve(''),
        WEBRTC_SERVER_BASE_URL:'',VIDEO_PROTOCOLS:[],ElMessage:{warning(){},info(){},success(){},error(){}},
        getVideoDeviceCatalog:()=>{calls.push('catalog');return Promise.resolve({devices:[]})},
        normalizeVideoDevice:device=>device,videoDeviceForProtocols:device=>device,matchesVideoDevice:()=>true})
    Object.assign(deps, extra)
    delete deps['module.exports']
    const component=new Function(...Object.keys(deps),code)(...Object.values(deps))
    const state=scope.run(()=>component.setup({},{expose(){}}))
    // Interaction cases start from an existing workspace; entry cases use the real defaults.
    if(configureWorkspace) {
        state.viewMode.value=view
        state.presentationMode.value=presentation
        state.layoutClosed.value=closed
        state.layoutDialogs.value=[layout.createEmptyVideoLayout({id:1000,count:presentation==='default'?1:count,variant:'grid',zIndex:3001,closed})]
    }
    return {state,calls,stop:()=>scope.stop()}
}
test('entry uses the requested default video presentation and collapsed catalogue before loading devices',()=>{
    for(const view of ['video','map','list']) for(const mode of ['default','grid','bottom']) {
        const h=square(view,mode,8,true,false),s=h.state,d=s.layoutDialogs.value[0]
        assert.equal(s.viewMode.value,'video');assert.equal(s.presentationMode.value,'default')
        assert.equal(d.layoutCount,1);assert.equal(s.layoutClosed.value,false)
        assert.ok(d.cameras.every(camera=>camera===null))
        assert.equal(s.devicePanelCollapsed.value,true);assert.deepEqual(h.calls,[]);h.stop()
    }
})
test('layouts and repeated bottom selection preserve the view and never auto-bind directory devices',()=>{
    for(const view of ['video','map','list']) {
        const h=square(view),s=h.state
        s.deviceList.value=[{id:'not-selected',deviceName:'Do not autoplay'}]
        for(const [count,variant] of [[1,'grid'],[8,'grid'],[2,'two-overlay'],[3,'three-left'],[25,'grid']]) {
            s.handleLayoutSelect(count,variant)
            assert.equal(s.viewMode.value,view);assert.equal(s.layoutDialogs.value[0].layoutCount,count)
            assert.ok(s.layoutDialogs.value[0].cameras.every(camera=>camera===null))
        }
        s.selectPresentation('bottom');s.selectPresentation('bottom')
        assert.equal(s.viewMode.value,view);assert.equal(s.layoutDialogs.value[0].layoutCount,4)
        s.selectPresentation('default');assert.equal(s.viewMode.value,view)
        assert.equal(s.layoutDialogs.value[0].layoutCount,1);assert.deepEqual(h.calls,[]);h.stop()
    }
})
test('bottom loads late catalogue entries and follows the filtered order up to 25 windows', async () => {
    const h = square()
    const s = h.state
    s.displaySettings.value.deviceTypes = ['CUSTOM']
    s.selectPresentation('bottom')
    const dialog = s.layoutDialogs.value[0]
    assert.deepEqual(dialog.cameras, [null, null, null, null])

    const devices = Array.from({length: 30}, (_, index) => ({id: `cam-${index}`, deviceName: `Camera ${index}`}))
    s.deviceList.value = devices
    await Vue.nextTick()
    assert.equal(dialog.layoutCount, 25)
    assert.deepEqual(dialog.cameras.map(camera => camera.id), devices.slice(0, 25).map(device => device.id))

    s.classificationDeviceIds.value = ['cam-27', 'cam-5']
    await Vue.nextTick()
    assert.deepEqual(dialog.cameras.map(camera => camera?.id ?? null), ['cam-5', 'cam-27', null, null])

    s.closeAllVideos()
    s.classificationDeviceIds.value = null
    await Vue.nextTick()
    assert.equal(dialog.layoutCount, 0)
    h.stop()
})
test('a custom 9×9 layout applies and can be reopened after collapsing or removing a window', () => {
    const h = square(), s = h.state, dialog = s.layoutDialogs.value[0]
    s.openCustomVideoDialogs()
    s.customRows.value = '10'
    s.customCols.value = '9'
    s.applyCustomLayout()
    assert.equal(s.showCustomLayout.value, true)
    assert.equal(dialog.layoutCount, 1)

    s.customRows.value = '9'
    s.applyCustomLayout()
    assert.equal(s.showCustomLayout.value, false)
    assert.equal(dialog.layoutCount, 81)
    assert.equal(dialog.layoutVariant, 'custom-9x9')
    assert.equal(new Set(dialog.windowIds).size, 81)
    s.closeAllVideos()
    assert.equal(dialog.layoutCount, 0)
    s.closeAllVideos()
    assert.equal(dialog.layoutCount, 81)
    assert.equal(dialog.layoutVariant, 'custom-9x9')
    s.removeDeviceFromWindow(dialog.id, 80)
    s.closeAllVideos()
    s.closeAllVideos()
    assert.equal(dialog.layoutCount, 80)
    assert.equal(dialog.layoutVariant, 'grid')
    h.stop()
})
test('closing the device catalog clears the current picker but preserves the video workspace', async () => {
    const h = square('video', 'grid', 4), s = h.state, dialog = s.layoutDialogs.value[0]
    dialog.cameras[0] = { id: 'camera-in-use' }
    s.addDeviceToWindow(dialog.id, 2)
    assert.equal(s.devicePanelCollapsed.value, false)
    assert.equal(s.devicePickerTarget.value.windowId, dialog.windowIds[2])
    await s.closeDevicePanel()
    assert.equal(s.devicePanelCollapsed.value, true)
    assert.equal(s.devicePickerTarget.value, null)
    assert.equal(dialog.layoutCount, 4)
    assert.equal(dialog.cameras[0].id, 'camera-in-use')
    s.collapseDevicePanel('right')
    assert.equal(s.devicePanelCollapsed.value, false)
    h.stop()
})
test('red phone removes the last slot without recreating a window',()=>{
    const h=square('list','grid',3),s=h.state,d=s.layoutDialogs.value[0]
    d.cameras=[{id:'a'},{id:'b'},{id:'c'}]
    s.removeDeviceFromWindow(d.id,1)
    assert.equal(d.layoutCount,2);assert.deepEqual(d.cameras.map(item=>item.id),['a','c'])
    s.removeDeviceFromWindow(d.id,1);s.removeDeviceFromWindow(d.id,0)
    const replacement=s.layoutDialogs.value[0]
    assert.equal(replacement.id,d.id);assert.equal(replacement.layoutCount,0);assert.equal(s.layoutClosed.value,true);assert.deepEqual(replacement.cameras,[])
    assert.equal(s.viewMode.value,'list');assert.equal(s.presentationMode.value,'grid')
    assert.deepEqual(h.calls,[]);h.stop()
})
test('double click enlarges the clicked source instead of playing the first directory row',()=>{
    const h=square('map','grid',3),s=h.state,d=s.layoutDialogs.value[0]
    d.cameras=[{id:'first'},null,{id:'clicked'}]
    s.handleVideoWindowDoubleClick(d.id,2)
    assert.equal(d.layoutCount,1);assert.equal(d.cameras[0].id,'clicked');assert.equal(s.viewMode.value,'map');h.stop()
})



test('an explicitly closed workspace stays empty in each view until a restore action',()=>{
    for(const view of ['video','map','list']) for(const mode of ['default','grid','bottom']) {
        const h=square(view,mode,8,true),s=h.state,d=s.layoutDialogs.value[0]
        assert.equal(d.layoutCount,0);assert.deepEqual(d.cameras,[])
        s.ensureLayoutDialog();assert.equal(d.layoutCount,0)
        s.deviceList.value=[{id:'a',deviceName:'A'}]
        assert.equal(d.layoutCount,0)
        s.restoreLayoutWindows(d.id)
        assert.equal(d.layoutCount,mode==='default'?1:8)
        assert.ok(d.cameras.every(camera=>!camera));assert.equal(s.layoutClosed.value,false)
        assert.equal(s.viewMode.value,view);h.stop()
    }
})
test('stale close and stale picker events cannot close or replace the next window',()=>{
    const h=square('video','grid',3),s=h.state,d=s.layoutDialogs.value[0]
    const oldId=d.windowIds[0]
    d.cameras=[{id:'a'},{id:'b'},{id:'c'}];d.activeWindowIndex=2
    s.addDeviceToWindow(d.id,0)
    s.removeDeviceFromWindow(d.id,0,oldId)
    assert.equal(d.activeWindowIndex,1);assert.equal(d.cameras[1].id,'c')
    s.removeDeviceFromWindow(d.id,0,oldId)
    assert.equal(d.layoutCount,2);assert.equal(d.cameras[0].id,'b')
    s.deviceList.value=[{id:'a'}];s.assignSelectedDevice({id:'a'})
    assert.equal(d.cameras[0].id,'b');h.stop()
})
test('explicit source selection after closing creates one new window and never plays a neighbour',()=>{
    for(const mode of ['default','grid','bottom']) {
        const h=square('list',mode,1),s=h.state,d=s.layoutDialogs.value[0],old=d.windowIds[0]
        s.removeDeviceFromWindow(d.id,0,old);assert.equal(d.layoutCount,0)
        s.handleDeviceSelect({id:'new',deviceName:'New'})
        assert.equal(d.layoutCount,1);assert.equal(d.cameras[0].id,'new')
        assert.notEqual(d.windowIds[0],old);assert.equal(s.viewMode.value,'list');h.stop()
    }
})

test('a scene point opens only its selected camera, including after a manual layout change or collapse', () => {
    const playHandler = descriptor.template.content.match(/<VideoSquareSceneWorkspace\b[^>]*@play="(\w+)"/)?.[1]
    assert.ok(playHandler)
    for (const view of ['topology', 'bim']) {
        for (const presentation of ['default', 'grid', 'bottom']) {
            const h = square(view, presentation, 4)
            try {
                const s = h.state
                const dialog = s.layoutDialogs.value[0]
                const before = { id: 'entrance', deviceName: 'Entrance' }
                const selected = { id: 'lobby', deviceName: 'Lobby' }
                s.displaySettings.value.deviceTypes = ['CUSTOM']
                s.deviceList.value = [before, selected]
                dialog.cameras[0] = before
                for (const collapse of [false, true]) {
                    if (collapse) {
                        s.handleLayoutSelect(4)
                        s.closeAllVideos()
                    }
                    s[playHandler](selected)
                    assert.equal(s.viewMode.value, view)
                    assert.equal(s.presentationMode.value, 'grid')
                    assert.equal(s.layoutClosed.value, false)
                    assert.equal(dialog.layoutCount, 1)
                    assert.deepEqual(dialog.cameras.map(camera => camera.id), [selected.id])
                    s[playHandler](before)
                    assert.deepEqual(dialog.cameras.map(camera => camera.id), [before.id])
                }
            } finally {
                h.stop()
            }
        }
    }
})

test('a changed grant set clears an open editor and drops its scheduled draft even if the login stays current',async()=>{
    let allowed=true
    const assistant={visible:Vue.ref(false),sceneScope:Vue.ref(0),sceneEditor:Vue.shallowRef(),sceneMode:Vue.ref(),scenePanelOpen:Vue.ref(false),sceneAllowed:()=>allowed}
    const h=square('bim','default',1,false,true,{inject:()=>assistant,assistantAuth:{getIdentitySnapshot:()=>({}),isIdentityCurrent:()=>true}})
    try {
        const prompts=[]
        h.state.bindSceneWorkspace('bim')({prefillPrompt:text=>prompts.push(text)})
        h.state.openSceneEditor('原身份的编辑要求')
        assert.equal(assistant.scenePanelOpen.value,true)
        allowed=false
        assistant.sceneScope.value++
        await Vue.nextTick()
        assert.equal(assistant.scenePanelOpen.value,false)
        assert.deepEqual(prompts,[])
        h.state.openSceneEditor('权限已撤回')
        assert.equal(assistant.scenePanelOpen.value,false)
        allowed=true
        assistant.sceneScope.value++
        h.state.openSceneEditor('新身份的编辑要求')
        await Vue.nextTick()
        assert.deepEqual(prompts,['新身份的编辑要求'])
    } finally {h.stop()}
})

test('switching view before its workspace mounts discards the draft for the previous view',async()=>{
    const assistant={visible:Vue.ref(false),sceneScope:Vue.ref(0),sceneEditor:Vue.shallowRef(),sceneMode:Vue.ref(),scenePanelOpen:Vue.ref(false),sceneAllowed:()=>true}
    const h=square('bim','default',1,false,true,{inject:()=>assistant,assistantAuth:{getIdentitySnapshot:()=>({}),isIdentityCurrent:()=>true}})
    try {
        const prompts=[]
        h.state.openSceneEditor('给园区增加剖面')
        h.state.viewMode.value='topology'
        h.state.bindSceneWorkspace('topology')({prefillPrompt:text=>prompts.push(text)})
        await Vue.nextTick()
        assert.deepEqual(prompts,[])
        h.state.openSceneEditor('高亮链路')
        await Vue.nextTick()
        assert.deepEqual(prompts,['高亮链路'])
    } finally {h.stop()}
})
