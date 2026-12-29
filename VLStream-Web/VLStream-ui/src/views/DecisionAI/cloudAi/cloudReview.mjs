/* SPDX-License-Identifier: MIT */
export function reviewDraft(rows = []) {
  const first = rows[0]
  const providerId = String(first?.reviewProviderId ?? '')
  const promptTemplate = first?.reviewPrompt || ''
  return {
    enabled: rows.some(row => row.reviewEnabled),
    providerId: rows.every(row => String(row.reviewProviderId ?? '') === providerId) ? providerId : '',
    promptTemplate: rows.every(row => (row.reviewPrompt || '') === promptTemplate) ? promptTemplate : ''
  }
}

export const selectedReviewModel = (draft, options) => options.find(item => String(item.id) === draft?.providerId)
export const validReview = (draft, options) => !draft?.enabled ||
  (selectedReviewModel(draft, options)?.available === true && draft.promptTemplate.length <= 2000)

export function reviewPayload(draft) {
  return draft.enabled
    ? { enabled: true, providerId: draft.providerId, promptTemplate: draft.promptTemplate.trim() }
    : { enabled: false }
}

// Creating/updating a GPU rule must preserve an existing binding's review unless explicitly configured.
export function newBindingReviews(models) {
  return Object.fromEntries(models.filter(row => row.review?.enabled).map(row => [row.modelId, reviewPayload(row.review)]))
}

export function reviewStatus(status) {
  return ({
    PENDING: '待复核', PROCESSING: '复核中', RETRY: '等待重试', CONFIRMED: '确认事件',
    REJECTED: '确认误报', MANUAL_REVIEW: '需要人工复核', ERROR: '复核失败'
  })[status] || '待复核'
}
