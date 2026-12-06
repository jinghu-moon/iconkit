import { describe, expect, it } from 'vitest'
import { kotlinSnippet, matches, type CatalogIcon } from '../catalog'

const icon = (style: string): CatalogIcon => ({
  iconId: 'tabler-' + style.toLowerCase() + '/' + style.toLowerCase() + '/HomeOffice',
  name: 'HomeOffice',
  style,
  kotlinReference: 'KitIcons.Tabler.' + style + '.HomeOffice',
  imports: [
    'com.iconkit.core.KitIcons',
    'com.iconkit.tabler.' + style.toLowerCase() + '.' + style,
    'com.iconkit.tabler.' + style.toLowerCase() + '.HomeOffice',
  ],
  thumbnail: 'thumbs/HomeOffice.png',
})

describe('catalog', () => {
  it('searches normalized names independently of the thumbnail', () => {
    expect(matches(icon('Outline'), 'home-office')).toBe(true)
    expect(matches(icon('Outline'), 'homeoffice')).toBe(true)
    expect(matches(icon('Outline'), 'home tablet')).toBe(false)
  })

  it('aliases same-named properties and deduplicates their shared imports', () => {
    const code = kotlinSnippet([icon('Outline'), icon('Filled')])
    expect(code).toContain('KitIcons.Tabler.Outline.TablerOutlineHomeOffice')
    expect(code).toContain('KitIcons.Tabler.Filled.TablerFilledHomeOffice')
    expect(code.match(/import com.iconkit.core.KitIcons/g)).toHaveLength(1)
  })
})
