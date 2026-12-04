// Never turn an unrelated follow-up or an inferred name into a write.
const unnamed = /^(?:(?:我想|我要|我需要|请|麻烦|帮我|给我|想要)\s*)*(?:建(?:立)?|新建|创建|添加|新增)(?:一?个)?(?:新的?)?(?:顶层)?算法分类[。！!]?$/u
const stop = /^(?:取消(?:本次(?:创建|办理|操作)?)?|别建了|不建了|不要建了|算了|不用了)[。！!]?$/u
export function categoryNameStep(text, pending, decision) {
    text=text.trim()
    if (pending && stop.test(text)) return {answer:'已取消创建算法分类。'}
    if (unnamed.test(text) && (decision.kind === 'ask_category_name' || decision.kind === 'workflow' || decision.answer))
        return {ask:true,answer:'新算法分类叫什么名字？回复名称即可，也可以说“取消”。'}
    if (!pending || !decision.categoryName) return null
    const value=decision.categoryName
    const clean=text.replace(/^(?:就叫|叫作|叫做|叫|名字叫|名称是|名称为)\s*/u,'').replace(/[。！!]$/u,'').trim()
    if (![value,'「'+value+'」','“'+value+'”','"'+value+'"'].includes(clean) ||
        !/^[\p{L}\p{N} _.-]{1,100}$/u.test(value) ||
        /不要|不建|先别|取消|算了|如果|能否|查询|删除|改名|再建|帮我|确认执行/u.test(value))
        return {ask:true,answer:'请单独回复分类名称，或说“取消”。尚未创建分类。'}
    return {question:'创建算法分类「'+value+'」'}
}

const annotationTypes = ['目标检测','图像分类','实例分割','语义分割']
// Only user-authored, quoted names can be offered to the planner as a prior reference.
export function previousDatasetCandidate(question = '') {
    const names = [...question.matchAll(/「([^「」]+)」|“([^“”]+)”|"([^"]+)"/gu)]
        .map(match => match[1] || match[2] || match[3])
    return names.length === 1 && /^[\p{L}\p{N} _.-]{1,100}$/u.test(names[0]) ? names[0] : undefined
}
export function datasetCreationStep(text, previous, decision) {
    const pending = previous?.pendingField
    if (decision.kind === 'ask_dataset_name' || decision.kind === 'workflow' || decision.answer) {
        // The relay may omit an optional field even for a complete, affirmative type phrase.
        const explicit = /^(?:(?:我想|我需要|我要|想|请|帮我|麻烦)\s*)*(?:建|建立|创建|新建|新增)(?:一?个)?(?:新的?)?(图像分类|物体检测|目标检测|实例分割|语义分割)数据集(?:项目)?[。！!]?$/u.exec(text.trim())
        const rawType = explicit?.[1] || (decision.kind === 'ask_dataset_name' ? decision.annotationType : undefined)
        const type = rawType === '物体检测' ? '目标检测' : rawType
        if (annotationTypes.includes(type))
            return {answer:'新的'+type+'数据集叫什么名字？',pendingField:'dataset_name',annotationType:type}
    }
    if (decision.kind === 'ask_dataset_name')
        return {answer:'新数据集叫什么名字？我会再和你核对标注类型。',pendingField:'dataset_name'}
    if (!['dataset_name','dataset_type'].includes(pending)) return null
    if (stop.test(text.trim())) return {answer:'已取消创建数据集。'}
    if (pending === 'dataset_type') {
        const type = text.trim() === '物体检测' ? '目标检测' : text.trim()
        if (annotationTypes.includes(type) && previous.datasetName)
            return {question:'创建'+type+'数据集「'+previous.datasetName+'」'}
        return null
    }
    if (!decision.datasetName) return null
    const name = categoryNameStep(text,true,{categoryName:decision.datasetName})
    if (!name?.question) return {...previous,answer:'请单独回复数据集名称，或说“取消”。'}
    if (annotationTypes.includes(previous.annotationType))
        return {question:'创建'+previous.annotationType+'数据集「'+decision.datasetName+'」'}
    return {answer:'「'+decision.datasetName+'」用于哪种标注？请选择目标检测、图像分类、实例分割或语义分割。',pendingField:'dataset_type',datasetName:decision.datasetName,
        replyChoices:annotationTypes.map(label=>({label,value:label}))}
}

export function namingContext(previous, question) {
    if (!previous?.resumeNaming) return previous
    return stop.test(question.trim()) || /^(?:就叫|名字叫|名称是|名称为|叫作|叫做)\s*\S/u.test(question.trim()) ? previous : undefined
}

export function answerWhileNaming(previous, answer) {
    if (!['category_name','dataset_name'].includes(previous?.pendingField)) return {answer,tools:[]}
    const dataset = previous.pendingField === 'dataset_name'
    return {answer:answer + '\n\n如果要继续创建' + (dataset ? '数据集' : '算法分类') + '，请回复“就叫……”并写上名称，也可以说“取消”。',
        tools:[],pendingField:previous.pendingField,resumeNaming:true,
        ...(dataset && annotationTypes.includes(previous.annotationType) ? {annotationType:previous.annotationType} : {})}
}
