import test from 'node:test'
import assert from 'node:assert/strict'
import { readShapes, serializeShapes, shapeError, polygonError } from '../src/views/DecisionAI/cloudAi/passageRules.mjs'

const line = { ax: 0, ay: 0.2, bx: 0.7, by: 0.2, positiveIn: false, classId: 0, keepAlerts: true }
const zone = {
  id: 'ecfad208-b2a1-427b-bd0d-3b7465668490', name: '车道', classId: 2,
  inertia: 3, loiteringTime: 4, alerts: true,
  points: [{ x: 0, y: 0 }, { x: 1, y: 0 }, { x: 0.5, y: 0.5 }, { x: 0, y: 1 }]
}

test('line, combined and zone-only settings round trip without creating an extra line', () => {
  for (const rule of [line, { ...line, zones: [zone] }, { classId: 2, keepAlerts: false, zones: [zone] }]) {
    const shapes = readShapes(rule)
    for (const item of shapes) assert.equal(shapeError(item, shapes), '')
    assert.deepEqual(serializeShapes(shapes, rule.keepAlerts), rule)
  }
})

test('editing a zone cannot mutate the saved binding and IDs survive renaming', () => {
  const shapes = readShapes({ ...line, zones: [zone] })
  shapes[1].points[0].x = 0.25
  shapes[1].name = '  北门  '
  assert.equal(zone.points[0].x, 0)
  const saved = serializeShapes(shapes, false)
  assert.equal(saved.zones[0].name, '北门')
  assert.equal(saved.zones[0].id, zone.id)
  assert.equal(saved.zones[0].classId, 2)
  assert.equal(saved.classId, 0)
})

test('crossed, undersized, unfinished or duplicate zones cannot be saved', () => {
  assert.ok(polygonError([{ x: 0, y: 0 }, { x: 1, y: 1 }, { x: 1, y: 0 }, { x: 0, y: 1 }]))
  assert.ok(polygonError([{ x: 0, y: 0 }, { x: 0.001, y: 0 }, { x: 0, y: 0.001 }]))
  const other = { ...zone, id: 'another', name: '  车道 ', closed: true }
  assert.ok(shapeError(other, [zone, other]))
  assert.ok(shapeError({ ...zone, closed: false }, [zone]))
  assert.ok(shapeError({ ...zone, closed: true, inertia: 0 }, [zone]))
  assert.ok(shapeError({ ...zone, closed: true, loiteringTime: 601 }, [zone]))
})
