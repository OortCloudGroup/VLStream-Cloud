// Page size that fills the visible height of a card grid, so a short page leaves no large blank
// region under the cards. The range matches the model list endpoints (12..48).
export function fitGridPageSize(grid, { area = grid, card, column = 290, row = 121, insetY = 22, reserved = 0 } = {}) {
  if (!grid) return null
  const height = area.clientHeight - insetY - reserved
  if (!grid.clientWidth || height <= 0) return null
  const columns = Math.max(1, Math.floor((grid.clientWidth + 10) / column))
  // `row` is the estimated card height plus the 10px grid gap, used until a card can be measured.
  const lines = Math.max(1, Math.floor((height + 10) / (card ? card.getBoundingClientRect().height + 10 : row)))
  return Math.max(12, Math.min(48, columns * lines))
}
