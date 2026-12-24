// Coordinates are relative to the source image, independent of its displayed size.
export function readShapes(rule) {
  const shapes = []
  if (rule?.ax != null) {
    shapes.push({
      id: 'line', classId: rule.classId, positiveIn: rule.positiveIn, closed: true,
      points: [{ x: rule.ax, y: rule.ay }, { x: rule.bx, y: rule.by }]
    })
  }
  for (const zone of rule?.zones || []) {
    shapes.push({ ...zone, points: zone.points.map(({ x, y }) => ({ x, y })), closed: true })
  }
  return shapes
}

export function serializeShapes(shapes, keepAlerts) {
  const line = shapes.find(shape => shape.id === 'line')
  const rule = { classId: (line || shapes[0]).classId, keepAlerts }
  if (line) {
    const [a, b] = line.points
    Object.assign(rule, { ax: a.x, ay: a.y, bx: b.x, by: b.y, positiveIn: line.positiveIn })
  }
  const zones = shapes.filter(shape => shape.id !== 'line')
  if (zones.length) {
    rule.zones = zones.map(({ id, name, classId, inertia, loiteringTime, alerts, points, campus, minPeople, startTime, endTime }) => ({
      id, name: name.trim(), classId, inertia, loiteringTime, alerts, points,
      ...(campus && { campus }),
      ...(campus === 'CROWD' && { minPeople }),
      ...(campus === 'HOURS' && { startTime, endTime })
    }))
  }
  return rule
}

export function applyCampusRule(shape, template) {
  for (const key of ['campus', 'campusMode', 'minPeople', 'startTime', 'endTime']) delete shape[key]
  if (!template) return
  shape.campus = template.code
  shape.campusMode = template.mode
  if (!template.classIds.includes(shape.classId)) shape.classId = template.classIds[0]
  shape.loiteringTime = template.seconds
  shape.alerts = true
  if (template.code === 'CROWD') shape.minPeople = 5
  if (template.code === 'HOURS') Object.assign(shape, { startTime: '22:00', endTime: '06:00' })
}

function cross(a, b, c) {
  return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
}

function intersects(a, b, c, d) {
  for (const axis of ['x', 'y']) {
    if (Math.max(a[axis], b[axis]) < Math.min(c[axis], d[axis]) ||
        Math.max(c[axis], d[axis]) < Math.min(a[axis], b[axis])) return false
  }
  return cross(a, b, c) * cross(a, b, d) <= 0 && cross(c, d, a) * cross(c, d, b) <= 0
}

export function polygonError(points) {
  const n = points.length
  if (n < 3) return '请至少标出三个顶点'
  let area = 0
  for (let i = 0; i < n; i++) {
    const a = points[i]
    const b = points[(i + 1) % n]
    if (a.x === b.x && a.y === b.y) return '请移开重合的顶点'
    area += a.x * b.y - b.x * a.y
    for (let j = i + 2; j < n; j++) {
      if (i === 0 && j === n - 1) continue
      if (intersects(a, b, points[j], points[(j + 1) % n])) return '区域边界不能交叉'
    }
  }
  return Math.abs(area) < 0.0002 ? '区域过小，请扩大范围' : ''
}

export function shapeError(shape, shapes) {
  if (shape.classId == null) return '请选择统计对象'
  if (shape.id === 'line') {
    const [a, b] = shape.points
    if (!b) return '请标出计数线的两个端点'
    return Math.hypot(b.x - a.x, b.y - a.y) < 0.05 ? '请延长计数线' : ''
  }
  const name = shape.name.trim().toLowerCase()
  if (!name) return '请输入区域名称'
  if (shapes.some(other => other.id !== shape.id && other.name?.trim().toLowerCase() === name)) return '区域名称重复'
  if (!Number.isInteger(shape.inertia) || shape.inertia < 1 || shape.inertia > 10) return '确认帧数应为 1–10'
  if (!Number.isInteger(shape.loiteringTime) || shape.loiteringTime < 0 || shape.loiteringTime > 600) return '停留时间应为 0–600 秒'
  if (shape.campus && shape.campusMode !== 'entry' && !shape.loiteringTime) return '持续时间至少为 1 秒'
  if (shape.campus === 'CROWD' && (!Number.isInteger(shape.minPeople) || shape.minPeople < 2 || shape.minPeople > 300)) return '聚集人数应为 2–300'
  if (shape.campus === 'HOURS' && (!shape.startTime || !shape.endTime || shape.startTime === shape.endTime)) return '请检查禁入时段'
  return polygonError(shape.points) || (shape.closed ? '' : '请先完成区域')
}
