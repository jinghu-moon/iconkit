export interface CatalogIcon {
  iconId: string
  name: string
  style: string
  kotlinReference: string
  imports: string[]
  thumbnail: string
  keywords?: string[]
}

export interface CatalogPack {
  artifact: string
  version: string
  label: string
  index: string
}

function words(value: string): string {
  return value.replace(/([a-z0-9])([A-Z])/g, '$1 $2').toLowerCase()
}

export function matches(icon: CatalogIcon, query: string): boolean {
  const description = words([icon.name, ...(icon.keywords ?? [])].join(' '))
  const terms = query.toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean)
  const joined = description.replace(/\s+/g, '')
  return terms.every((term) => description.includes(term) || joined.includes(term))
}

export function kotlinSnippet(icons: CatalogIcon[]): string {
  const paths = [...new Set(icons.flatMap((icon) => icon.imports))].sort()
  const counts = new Map<string, number>()
  for (const path of paths) {
    const name = path.split('.').at(-1)!
    counts.set(name, (counts.get(name) ?? 0) + 1)
  }
  const used = new Set(counts.keys())
  const rendered = new Map<string, string>()
  for (const path of paths) {
    const name = path.split('.').at(-1)!
    if (counts.get(name) === 1) {
      rendered.set(path, name)
      continue
    }
    const context = path.split('.').slice(2, -1)
    const base = context.map((part) => part[0]!.toUpperCase() + part.slice(1)).join('') + name
    let alias = base
    for (let suffix = 2; used.has(alias); suffix++) alias = base + suffix
    used.add(alias)
    rendered.set(path, alias)
  }
  const imports = paths.map((path) => {
    const alias = rendered.get(path)!
    return 'import ' + path + (path.endsWith('.' + alias) ? '' : ' as ' + alias)
  })
  const references = icons.map((icon) => {
    const original = icon.kotlinReference.split('.')
    return original.map((name, index) => {
      const path = index === 0 ? icon.imports[0] : icon.imports.slice(1).find((item) => item.endsWith('.' + name))
      return (path && rendered.get(path)) || name
    }).join('.')
  })
  return [...imports, '', ...references].join('\n')
}
