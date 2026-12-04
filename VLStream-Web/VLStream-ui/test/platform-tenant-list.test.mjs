import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
const component = readFileSync(new URL('../src/layout/platform-header/PlatformTenantDialog.vue',import.meta.url),'utf8').replaceAll('\r\n','\n')
const load = component.match(/async function loadOrganizations\(\) \{([\s\S]*?)\n\}\nonMounted/)[1]
test('organization lookup distinguishes failure, successful retry, and an empty list', async () => {
  const model = Object.fromEntries(['listUnavailable','loading','tenantList','currentTenant','fullRemark'].map(key=>[key,{value:null}]))
  let result = null
  const run = new Function('state', 'lookup', 'detail', `const {listUnavailable,loading,tenantList,currentTenant,fullRemark}=state;
    const getPlatformUserTenants=lookup, getPlatformTenantDetail=detail, props={tenantId:'current'};
    return (async()=>{${load}})();`)
  const refresh = () => run(model,async()=>{if(!result) throw Error('unavailable');return result},async()=>({}))
  await refresh()
  assert.equal(model.listUnavailable.value,true)
  result=[{tenant_id:'current'},{tenant_id:'another'}]
  await refresh()
  assert.equal(model.listUnavailable.value,false)
  assert.deepEqual(model.tenantList.value,[{tenant_id:'another'}])
  result=[]
  await refresh()
  assert.equal(model.listUnavailable.value,false)
  assert.deepEqual(model.tenantList.value,[])
})
