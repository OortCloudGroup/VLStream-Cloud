import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { setImmediate as tick } from 'node:timers/promises'

const body = readFileSync(new URL('../src/views/AIComputingScheduling/MyTrainingTasks.vue', import.meta.url), 'utf8')
  .split('<script setup>')[1].split('</script>')[0].replace(/^import [\s\S]*? from '[^']+'\s*$/gm, '')

const first = { serverId: 'gpu:-9007199254740995', serverName: 'One', training: 1, inference: 2, total: 3 }
const second = { serverId: 'gpu:2', serverName: 'Two', training: 0, inference: 0, total: 0 }
const tasks = [
  { id: 'a', source: 'TRAINING', kind: 'TRAINING', environment: 'workup', remote: true, canOpen: true },
  { id: 'b', source: 'REVIEW', kind: 'INFERENCE', environment: 'local', remote: false, canOpen: true },
  { id: 'c', source: 'SCHEDULE', kind: 'INFERENCE', environment: 'local', remote: false, canOpen: false }
]

function fixture() {
  const paths = [], requests = []
  let active = true
  const deps = {
    useRouter: () => ({ push: path => paths.push(path) }), useRoute: () => ({ query: {} }),
    ref: value => ({ value }), reactive: value => value, computed: get => ({ get value() { return get() } }),
    onMounted() {}, watch() {}, onUnmounted() {}, translatePhrase: s => s, translateUiMessage: s => s,
    authManager: { getIdentitySnapshot: () => 'session', isIdentityCurrent: () => active },
    listComputeTasks: params => new Promise(resolve => {
      requests.push({ params, finish: (server = first, records = tasks, servers = [first, second]) => resolve({
        data: { serverId: server?.serverId, servers, records, total: records.length, counts: server }
      }) })
    })
  }
  const expose = '\nreturn { loadTasks, selectServer, selectKind, openRow, pollTasks, draft, applyFilters, visibleRecords, activeServerId, kindTabs, current, identityChanged, serverLabel, filteredServers, serverKeyword, activeServerTitle, emptyStateTitle }'
  const page = new Function(...Object.keys(deps), body + expose)(...Object.values(deps))
  return { page, paths, requests, invalidate() { active = false } }
}

test('server selection and permission boundary survive pagination, filters and late requests', async () => {
  const { page, requests, paths } = fixture()
  const loading = page.loadTasks()
  assert.equal(requests[0].params.serverId, undefined)
  requests[0].finish()
  await loading
  assert.equal(page.activeServerId.value, first.serverId)
  assert.deepEqual(page.kindTabs.value.map(t => t.count), [3, 1, 2])
  page.visibleRecords.value.forEach(page.openRow)
  assert.deepEqual(paths, ['/vlstream/device'])
  page.current.value = 4
  page.draft.name = '草稿'
  page.pollTasks()
  assert.equal(requests[1].params.name, undefined)
  page.selectKind('INFERENCE')
  assert.equal(requests[2].params.current, 1)
  assert.equal(requests[2].params.kind, 'INFERENCE')
  assert.equal(requests[2].params.serverId, first.serverId)
  page.selectServer(second)
  assert.equal(requests[3].params.serverId, second.serverId)
  assert.equal(page.visibleRecords.value.length, 0)
  requests[3].finish(second, [])
  requests[1].finish()
  requests[2].finish()
  await tick()
  assert.equal(page.activeServerId.value, second.serverId)
  assert.equal(page.visibleRecords.value.length, 0)
  page.applyFilters()
  assert.equal(requests[4].params.name, '草稿')
  assert.equal(requests[4].params.serverId, second.serverId)
  requests[4].finish(null)
  await tick()
  assert.deepEqual(page.visibleRecords.value, [])
})

test('a late response from an old login clears the overview and cannot open a task', async () => {
  const { page, requests, paths, invalidate } = fixture()
  const loading = page.loadTasks()
  invalidate()
  requests[0].finish()
  await loading
  assert.equal(page.identityChanged.value, true)
  assert.deepEqual(page.visibleRecords.value, [])
  page.openRow(tasks[1])
  assert.deepEqual(paths, [])
})

test('legacy server labels preserve the version and the source name for search without changing the id', async () => {
  const { page, requests } = fixture()
  const loading = page.loadTasks()
  const old = { ...first, serverName: 'YOLOv8 training server' }
  requests[0].finish(first)
  await loading
  assert.equal(page.serverLabel(old.serverName), '小模型训练服务器 v8')
  assert.equal(page.serverLabel('My custom training server'), 'My custom training server')
  const active = page.filteredServers.value.find(s => s.serverId === first.serverId)
  active.serverName = old.serverName
  assert.equal(page.activeServerTitle.value, '小模型训练服务器 v8')
  for (const search of ['小模型', 'yolov8']) {
    page.serverKeyword.value = search
    assert.deepEqual(page.filteredServers.value.map(s => s.serverId), [first.serverId])
  }
  assert.equal(active.serverName, old.serverName)
})

test('the zero-task market server stays selected through polling and uses the empty state', async () => {
  const { page, requests } = fixture()
  const idle = { ...second, serverName: 'Free 1', serverId: 'market:' + 'a'.repeat(64) }
  const start = page.loadTasks()
  requests[0].finish(first, tasks, [first, idle])
  await start
  page.selectServer(idle)
  assert.equal(requests[1].params.serverId, idle.serverId)
  requests[1].finish(idle, [], [first, idle])
  await tick()
  assert.equal(page.activeServerTitle.value, idle.serverName)
  assert.deepEqual(page.kindTabs.value.map(t => t.count), [0, 0, 0])
  assert.deepEqual(page.visibleRecords.value, [])
  assert.equal(page.emptyStateTitle.value, '当前服务器暂无算力任务')
  page.pollTasks()
  assert.equal(requests[2].params.serverId, idle.serverId)
  requests[2].finish(idle, [], [idle, first])
  await tick()
  assert.equal(page.activeServerId.value, idle.serverId)
  assert.deepEqual(page.visibleRecords.value, [])
})
