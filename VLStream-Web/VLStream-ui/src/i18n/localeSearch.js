export const normalizeSearchText = value =>
  String(value || '').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().trim()

export const matchesLocale = (option, query) => {
  const q = normalizeSearchText(query)
  if (!q) return true
  return [option.name, option.shortName, option.english, option.chinese, option.code]
    .some(v => normalizeSearchText(v).includes(q))
}

export const groupLocaleOptions = (options, query, labels = {}) => [
  { key: 'common', label: labels.common || '', options: options.filter(o => o.group === 'common' && matchesLocale(o, query)) },
  { key: 'more', label: labels.more || '', options: options.filter(o => o.group !== 'common' && matchesLocale(o, query)) }
].filter(g => g.options.length > 0)
