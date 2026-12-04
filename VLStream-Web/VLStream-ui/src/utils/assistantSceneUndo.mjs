const command = /^(?:请|麻烦)?(?:帮我)?(?:撤销|回退|还原)(?:刚才的?|上一次的?|最近的?|当前的?)?(?:(BIM|拓扑|时序图)(?:场景|视图)?|(?:个人)?(?:场景|视图))(?:的?(?:编辑|修改|改动))?(?:到上一版)?[。！]?$/i
const modes = {bim:'BIM',topology:'拓扑'}
const result = answer => ({data:{answer,tools:[],sources:['视频广场个人视图']}})
const normalizeCommand = question => question.trim().replace(/\s*(BIM)\s*/gi, '$1')
export const startsSceneUndo = question => command.test(normalizeCommand(question))

export function createSceneUndo(loadApi, activeMode, notify) {
    let pending
    return async (body,ctx) => {
        const text=body.question.trim(), start=command.exec(normalizeCommand(text))
        if (start) pending={conversation:body.conversationId,identity:ctx.identityCurrent,expires:Date.now()+300000,
            mode:start[1] ? (/bim/i.test(start[1])?'bim':'topology') : activeMode()}
        else if (!body.resume || pending?.conversation!==body.conversationId) pending=null
        const f=pending
        if (!f) return null
        const valid=()=>f.identity() && ctx.current() && ctx.allowed('/video-square') && Date.now()<f.expires
        if (!valid()) {pending=null;return result('场景回退预览已失效，请重新发起。')}
        if (/^(取消|算了)$/.test(text)) {pending=null;return result('已取消回退。')}
        if (!f.mode && !start) f.mode=/^BIM(?:视图)?$/i.test(text)?'bim':/^(拓扑|时序图)(视图)?$/.test(text)?'topology':null
        if (!f.mode) return result('要回退哪个个人视图？请回复 BIM 或拓扑。')
        const api=await loadApi()
        if (!valid()) {pending=null;return result('身份或权限已变化，请重新发起。')}
        const options={signal:ctx.signal}
        if (f.revision==null) {
            const {data}=await api.getVideoSquareScene(f.mode,options)
            if (!valid()) {pending=null;return result('身份或权限已变化，请重新发起。')}
            if (!Number.isSafeInteger(data?.revision) || !(data.scene?.undoCount>0)) {
                pending=null;return result('当前个人'+modes[f.mode]+'视图没有可回退的上一版。')
            }
            f.revision=data.revision
            return result('将把个人'+modes[f.mode]+'视图「'+data.scene.title+'」从 v'+f.revision+' 回退一版。回复“确认回退”执行，或回复“取消”。')
        }
        if (text!=='确认回退') return result('如需回退预览中的个人'+modes[f.mode]+'视图，请回复“确认回退”或“取消”。')
        pending=null
        const {data}=await api.undoVideoSquareScene(f.mode,{revision:f.revision},options)
        if (!valid() || data?.revision!==f.revision+1 || !data.scene) return result('未核实回退结果，请重新查看个人视图。')
        notify(f.mode)
        return result('个人'+modes[f.mode]+'视图已回退至「'+data.scene.title+'」，当前版本 v'+data.revision+'。')
    }
}
