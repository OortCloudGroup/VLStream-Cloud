import test from 'node:test'
import assert from 'node:assert/strict'
import { actionMenuPages, assistantCapabilityExamples, assistantMenuPages, assistantPromptExample, matchAssistantNavigation, personalWorkOrderQuestions, visibleAssistantStarters } from '../src/utils/assistantNavigation.mjs'

const leaf = (path, title) => ({ path, meta: { title } })
const groups = [
    leaf('/workspace', '工作台'),
    { ...leaf('', '云端智能'), children: [leaf('/cloud-algorithm-config', '算法配置')] },
    { ...leaf('', '端侧智能'), children: [leaf('/algorithm-arrangement', '算法配置')] },
    leaf('/compute-market', '算力市场'),
]
const pages = assistantMenuPages(groups, title => ({ '算力市场': 'Compute market' })[title] ?? title)
const match = text => matchAssistantNavigation(text, pages).map(page => page.path)

test('the global input suggests an authorized query and shortens the device example on small screens', () => {
    const devices = path => path === '/video-square'
    assert.equal(assistantPromptExample(devices, false), '问 VLS 助手：现在有多少台设备在线？')
    assert.equal(assistantPromptExample(devices, true), '问 VLS：有几台设备在线？')
    assert.match(assistantPromptExample(path => path === '/algorithm-training', false), /训练任务/)
    assert.match(assistantPromptExample(path => path === '/data-management', true), /数据集/)
    assert.match(assistantPromptExample(path => path === '/event-management', false), /告警/)
    assert.match(assistantPromptExample(() => false, true), /我能使用哪些功能/)
})

test('opens console pages in either language and disambiguates repeated titles by group', () => {
    assert.deepEqual(match('请帮我打开算力市场页面。'), ['/compute-market'])
    assert.deepEqual(match('Open Compute market page'), ['/compute-market'])
    assert.deepEqual(match('进入算法配置'), ['/cloud-algorithm-config', '/algorithm-arrangement'])
    assert.deepEqual(match('打开端侧智能的算法配置'), ['/algorithm-arrangement'])
})

test('only the current menu can supply destinations and writes are never consumed as a page lookup', () => {
    assert.deepEqual(match('打开用户管理'), [])
    assert.deepEqual(match('打开https://example.org'), [])
    assert.deepEqual(match('把名称改为算力市场'), [])
    assert.deepEqual(match('打开算力市场并删除记录'), [])
})

test('routes action requests by an authorized menu name, distinguishing quoted data, counts and ambiguous titles', () => {
    const targets = text => actionMenuPages(text, pages).map(page => page.path)
    assert.deepEqual(targets('请帮我在算力市场打开申请表单'), ['/compute-market'])
    assert.deepEqual(targets('将「名称」设为「算力市场」'), [])
    assert.deepEqual(targets('算力市场今天新增了多少项？'), [])
    assert.deepEqual(targets('请在算法配置页面添加新的配置'), ['/cloud-algorithm-config', '/algorithm-arrangement'])
    assert.deepEqual(targets('请在云端智能的算法配置页面新建配置'), ['/cloud-algorithm-config'])
    assert.deepEqual(targets('请在用户管理添加账号'), [])
})

import { platformCatalogDestination, platformCatalogLink } from '../src/utils/assistantNavigation.mjs'
test('external capability navigation only opens configured catalog pages and never forwards credentials',()=>{
    assert.equal(platformCatalogDestination('帮我打开物模型管理页面'),'thingModel')
    assert.equal(platformCatalogDestination('进入协议解析器目录'),'parser')
    assert.equal(platformCatalogDestination('我能用哪些物模型和协议解析器？'),null)
    assert.equal(platformCatalogDestination('打开物模型并删除'),null)
    assert.equal(platformCatalogLink('parser','https://platform.test/bus/apaas-web/loginPage/index.html?token=private'),'https://platform.test/bus/apaas-web/supplier_manage/index.html#/parser')
    assert.equal(platformCatalogLink('https://other.test','https://platform.test/login/index.html'),'')
})

test('capability examples follow the visible menus even without a home suggestion', () => {
    const starters = [{path:'/video-square', question:'设备在线多少台？'}]
    const examples = assistantCapabilityExamples(pages, '/algorithm-arrangement', starters)
    assert.equal(examples[0], '打开端侧智能的算法配置')
    assert.deepEqual(matchAssistantNavigation(examples[0], pages).map(p => p.path), ['/algorithm-arrangement'])
    assert.ok(!examples.includes(starters[0].question))
    assert.deepEqual(assistantCapabilityExamples([], '/video-square', starters), [])
})
test('model example budget preserves the active page in a large menu', () => {
    const many = assistantMenuPages(Array.from({length:20}, (_, i) => leaf('/menu'+i,'目录'+i)))
    const examples = assistantCapabilityExamples(many,'/menu19',[])
    assert.equal(examples.length,12)
    assert.equal(examples[0],'打开目录19')
})

test('personal work-order starters only offer the granted queue and prioritize the current page', () => {
    for (const item of personalWorkOrderQuestions) {
        const menu = assistantMenuPages([leaf(item.path,item.label)])
        assert.deepEqual(visibleAssistantStarters(personalWorkOrderQuestions, menu, '/workspace'), [item])
        assert.deepEqual(assistantCapabilityExamples(menu, item.path, personalWorkOrderQuestions), [item.question])
    }
    const starters = [...Array.from({length:5}, (_,i) => ({path:'/other'+i})), ...personalWorkOrderQuestions]
    const menu = starters.map(({path}) => ({path}))
    assert.deepEqual(visibleAssistantStarters(starters,menu,personalWorkOrderQuestions[2].path),
        [personalWorkOrderQuestions[2], ...starters.slice(0,4)])
})
