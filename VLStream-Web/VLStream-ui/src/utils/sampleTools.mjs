// These are direct views of existing dataset operations. Keep menu and router in sync.
export const annotationTools = [
  { path: '/data-augmentation', name: 'DataAugmentation', mode: 'augment', title: '数据增强', hint: '勾选已标注的原图，批量生成旋转、裁剪、翻转或调色后的训练样本。' },
  { path: '/synthetic-review', name: 'SyntheticReview', mode: 'synthetic', title: '合成样本审核', hint: '检查合成图片的真实性和相关性，通过后入库。' },
]

export const iterationTools = [
  { path: '/sample-return', name: 'SampleReturn', mode: 'return', title: '样本回流', hint: '上传新图片或勾选已有样本，标记误检、漏检和难例。' },
  { path: '/quality-analysis', name: 'QualityAnalysis', mode: 'quality', title: '质量分析', hint: '按回流类型查看审核、标注和训练可用情况。' },
  { path: '/augmentation-analysis', name: 'AugmentationAnalysis', mode: 'effects', title: '增强效果分析', hint: '选择同一算法的两次训练，对比样本用量和验证指标。' }
]

export const sampleTools = [...annotationTools, ...iterationTools]

const datasetPaths = new Set(['/data-management', ...sampleTools.map(tool => tool.path)])

export function datasetMenuTarget(path, route) {
  if (!datasetPaths.has(path) || !datasetPaths.has(route.path)) return path
  const dataset = route.query.dataset || route.query.project
  return typeof dataset === 'string' && /^\d+$/.test(dataset) ? { path, query: { dataset } } : path
}
