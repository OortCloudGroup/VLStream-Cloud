// Package keys match tools/campus/models.json. They describe evaluation inputs, not installed models.
const guides = new Map()
function group(topic, pairs) {
  for (const [names, model, labels] of pairs) {
    for (const name of names.split('、')) guides.set(name, { topic, model, labels })
  }
}
group('校园行为', [
  ['学生打架检测、校园霸凌预警', 'fight', 'Violence'],
  ['攀爬围栏检测、天台闯入、异常聚集、人员徘徊', 'coco', 'person'],
  ['人员摔倒', 'fall8', 'Fallen'],
  ['吸烟检测', 'smoking', 'Cigarette / Vape']
])
group('车辆与车库', [
  ['车辆检索、车辆轨迹、车辆违停、通道堵塞', 'coco', 'car / truck / bus'],
  ['两轮电动车监测、电动车违停', 'ebike', 'vehicle'],
  ['学生进入车库', 'coco', 'person'],
  ['烟火检测', 'fire', 'fire / smoke']
])
group('后厨安全', [
  ['厨房抽烟', 'smoking', 'Cigarette / Vape'],
  ['未戴厨师帽', 'kitchen', 'Bare Hair'],
  ['未戴手套', 'kitchen', 'Bare Hand'],
  ['未穿厨师服', '', 'no_chef_uniform / no_uniform'],
  ['鼠患检测', 'mouse', 'Mouse'],
  ['非允许时段进入', 'coco', 'person']
])
group('校园周界', [['周界入侵', 'coco', 'person']])
group('公共设施', [['校区标识牌破坏、草坪踩踏、公共物品破坏', 'coco', 'person']])
group('值班与门禁', [
  ['人员离岗、非授权进入', 'coco', 'person'],
  ['睡岗检测', 'duty', 'sleeping'],
  ['玩手机检测', 'coco', 'cell phone']
])

export function campusGuide(algorithm, repositoryName) {
  if (!algorithm?.catalogSeed || algorithm.category !== 'detect' ||
      (algorithm.catalogName || repositoryName) !== '智慧校园') return
  return guides.get(algorithm.name)
}

// Keep the original slide photos intact. Frame the image above any title band in the card.
function photo(file, subtitle, position = '50% 50%', scale = 1, origin = '50% 50%') {
  return {
    src: new URL(`../assets/algorithm-covers/smart-campus/${file}`, import.meta.url).href,
    subtitle,
    style: { objectPosition: position, scale, transformOrigin: origin }
  }
}

const photos = {
  校园霸凌预警: photo('校园霸凌预警.png', 'Bullying Alert', '50% 26%', 1.12),
  攀爬围栏检测: photo('攀爬围栏检测.png', 'Fence Climbing Detection', '50% 40%', 1.08),
  天台闯入: photo('天台闯入.png', 'Rooftop Intrusion', '50% 24%', 1.1),
  车辆检索: photo('车辆检索.webp', 'Vehicle Search', '65% 50%'),
  // Mirror the road so the actions menu clears the tracked car on narrow cards.
  车辆轨迹: photo('车辆轨迹.webp', 'Vehicle Tracking', '80% 12%', '-1 1'),
  两轮电动车监测: photo('两轮电动车监测.webp', 'E-Bike Detection', '65% 50%'),
  电动车违停: photo('电动车违停.png', 'E-Bike Parking Violation', '50% 50%', 1.32),
  学生进入车库: photo('学生进入车库.webp', 'Garage Entry Alert', '65% 43%'),
  非允许时段进入: photo('非允许时段进入.webp', 'After-Hours Entry', '64% 38%'),
  玩手机检测: photo('玩手机检测.png', 'Mobile Phone Detection', '50% 16%', 1.2, '50% 25%'),
  草坪踩踏: photo('草坪踩踏.png', 'Lawn Intrusion', '50% 15%', 1.2, '50% 25%'),
  公共物品破坏: photo('公共物品破坏.png', 'Property Damage', '50% 46%', 1.08),
  睡岗检测: photo('睡岗检测.png', 'Sleeping on Duty', '50% 30%', 1.17, '50% 40%')
}

export function campusPhoto(algorithm, repositoryName) {
  if (algorithm?.imageUrl || algorithm?.imagePreviewUrl || !campusGuide(algorithm, repositoryName)) return
  return photos[algorithm.name]
}
