<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import {
  IconCheck, IconChevronDown, IconChevronLeft, IconChevronRight, IconCode, IconCopy, IconEye, IconIcons,
  IconSearch, IconStack2, IconWorld, IconX,
} from '@tabler/icons-vue'
import { kotlinSnippet, matches, type CatalogIcon, type CatalogPack } from './catalog'
import FilterDropdown from './FilterDropdown.vue'
import { libraryName, locale, number, packName, resultCount, styleName, t } from './i18n'
import RenderComparison from './RenderComparison.vue'

type Row = CatalogIcon & { pack: CatalogPack; imageUrl: string; comparisonDir: string }
const rows = ref<Row[]>([])
const packs = ref<CatalogPack[]>([])
const errors = ref<string[]>([])
const query = ref('')
const packFilter = ref('')
const style = ref('')
const page = ref(0)
const selected = ref<Row[]>([])
const selectionExpanded = ref(false)
const comparison = ref<Row>()
const status = ref<'copied' | 'copyFailed'>()
const loading = ref(true)
const pageSize = 32

const styles = computed(() => [...new Set(rows.value.map((icon) => icon.style))].sort())
const packOptions = computed(() => [
  { value: '', label: t('allPacks') },
  ...packs.value.map((pack) => ({ value: pack.artifact, label: packName(pack.label) })),
])
const styleOptions = computed(() => [
  { value: '', label: t('allStyles') },
  ...styles.value.map((item) => ({ value: item, label: styleName(item) })),
])
const filtered = computed(() => rows.value.filter((icon) =>
  (!packFilter.value || icon.pack.artifact === packFilter.value)
  && (!style.value || icon.style === style.value)
  && matches(icon, query.value),
))
const groupByLibrary = computed(() => !packFilter.value && query.value.trim().length > 0)
const resultGroups = computed(() => {
  if (!groupByLibrary.value) return [{ library: '', icons: filtered.value }]

  const libraries = new Map<string, Row[]>()
  for (const icon of filtered.value) {
    const name = libraryName(icon.pack.label)
    const group = libraries.get(name)
    if (group) group.push(icon)
    else libraries.set(name, [icon])
  }
  return Array.from(libraries, ([library, icons]) => ({ library, icons }))
})
const visibleGroups = computed(() => {
  const start = page.value * pageSize
  const end = start + pageSize
  let offset = 0
  return resultGroups.value.flatMap(({ library, icons }) => {
    const from = Math.max(0, start - offset)
    const to = Math.min(icons.length, end - offset)
    offset += icons.length
    return from < to ? [{ library, count: icons.length, icons: icons.slice(from, to) }] : []
  })
})
const snippet = computed(() => kotlinSnippet(selected.value))
const selectedIds = computed(() => new Set(selected.value.map((icon) => icon.iconId)))
const lastPage = computed(() => Math.max(0, Math.ceil(filtered.value.length / pageSize) - 1))
watch([query, packFilter, style], () => { page.value = 0 })

function variant(icon: Row) {
  return packName(icon.pack.label) + ' · ' + styleName(icon.style)
}

function description(icon: Row) {
  return icon.name + ' · ' + variant(icon)
}

async function json(url: string) {
  const response = await fetch(url)
  const value = await response.json()
  if (!response.ok) throw new Error(value.error || response.statusText)
  return value
}

onMounted(async () => {
  try {
    packs.value = await json('/api/packs')
    const results = await Promise.allSettled(packs.value.map(async (pack) => {
      const index: { icons: CatalogIcon[] } = await json(pack.index)
      const directory = new URL('.', new URL(pack.index, location.origin))
      return index.icons.map((icon) => ({
        ...icon, pack, imageUrl: new URL(icon.thumbnail, directory).href,
        comparisonDir: new URL(icon.thumbnail.replace(/^thumbs\//, 'comparison/').replace(/\.png$/, '/'), directory).href,
      }))
    }))
    results.forEach((result, index) => {
      if (result.status === 'fulfilled') rows.value.push(...result.value)
      else {
        const pack = packs.value[index]!
        errors.value.push(pack.label + ' ' + pack.version + '. ' + String(result.reason))
      }
    })
    const outline = 'iconkit-tabler-outline'
    if (rows.value.some((icon) => icon.pack.artifact === outline)) packFilter.value = outline
  } catch (error) {
    errors.value.push(String(error))
  } finally {
    loading.value = false
  }
})

function toggle(icon: Row) {
  status.value = undefined
  if (selectedIds.value.has(icon.iconId)) {
    selected.value = selected.value.filter((item) => item.iconId !== icon.iconId)
  } else {
    selected.value = [...selected.value, icon]
  }
}

async function copy() {
  try {
    await navigator.clipboard.writeText(snippet.value)
    status.value = 'copied'
  } catch {
    status.value = 'copyFailed'
  }
}
</script>

<template>
  <main class="shell">
    <header class="page-header">
      <div class="identity">
        <div class="brand"><span><IconIcons aria-hidden="true" /></span>{{ t('brand') }}</div>
        <h1>{{ t('heading') }}</h1>
      </div>
      <div class="language" role="group" :aria-label="t('language')">
        <IconWorld aria-hidden="true" />
        <button type="button" lang="en" aria-label="English" :aria-pressed="locale === 'en'" @click="locale = 'en'">EN</button>
        <button type="button" lang="zh-CN" aria-label="简体中文" :aria-pressed="locale === 'zh-CN'" @click="locale = 'zh-CN'">简中</button>
      </div>
    </header>

    <div class="toolbar">
      <div class="search">
        <IconSearch aria-hidden="true" />
        <input v-model="query" :aria-label="t('search')" type="search" :placeholder="t('searchPlaceholder')">
        <button v-if="query" type="button" class="icon-button" :aria-label="t('clearSearch')" :title="t('clearSearch')" @click="query = ''">
          <IconX aria-hidden="true" />
        </button>
      </div>
      <FilterDropdown v-model="packFilter" :label="t('pack')" :options="packOptions" />
      <FilterDropdown v-model="style" :label="t('style')" :options="styleOptions" align-end />
    </div>
    <p v-for="error in errors" :key="error" class="error" role="alert">
      <strong>{{ t('catalogError') }}</strong> {{ error }}
    </p>

    <div class="workspace">
      <section class="results" :aria-label="t('results')">
        <p v-if="loading" class="result-message" role="status">{{ t('loading') }}</p>
        <p v-else-if="!packs.length && !errors.length" class="result-message">{{ t('noPacks') }}</p>
        <p v-else-if="!filtered.length" class="result-message">{{ t('noResults') }}</p>
        <template v-else>
          <nav class="results-bar" :aria-label="t('pages')">
            <strong>{{ resultCount(filtered.length) }}</strong>
            <div v-if="lastPage > 0" class="paging">
              <button type="button" class="icon-button" :aria-label="t('previous')" :title="t('previous')" :disabled="page === 0" @click="page--">
                <IconChevronLeft aria-hidden="true" />
              </button>
              <span :aria-label="t('pagePosition', { current: number(page + 1), total: number(lastPage + 1) })">{{ number(page + 1) }} / {{ number(lastPage + 1) }}</span>
              <button type="button" class="icon-button" :aria-label="t('next')" :title="t('next')" :disabled="page === lastPage" @click="page++">
                <IconChevronRight aria-hidden="true" />
              </button>
            </div>
          </nav>
          <div v-for="group in visibleGroups" :key="group.library" class="result-group"
            :role="group.library ? 'group' : undefined" :aria-label="group.library || undefined">
            <header v-if="group.library" class="result-group-header">
              <h2>{{ group.library }}</h2>
              <span>{{ resultCount(group.count) }}</span>
            </header>
            <div class="grid">
              <button
                v-for="icon in group.icons" :key="icon.iconId" class="tile" type="button"
                :aria-pressed="selectedIds.has(icon.iconId)"
                :aria-label="description(icon)" :title="description(icon)"
                @click="toggle(icon)"
              >
                <span v-if="selectedIds.has(icon.iconId)" class="tile-check"><IconCheck aria-hidden="true" /></span>
                <img :src="icon.imageUrl" alt="" loading="lazy" width="32" height="32">
                <strong>{{ icon.name }}</strong>
                <small>{{ group.library === packName(icon.pack.label) ? styleName(icon.style) : packName(icon.pack.label) }}</small>
              </button>
            </div>
          </div>
        </template>
      </section>

      <aside class="selection" :aria-label="t('selection')" :class="{ 'selection-expanded': selectionExpanded }">
        <header class="selection-header">
          <IconStack2 aria-hidden="true" />
          <h2>{{ t('selection') }}</h2>
          <span>{{ number(selected.length) }}</span>
          <button class="icon-button selection-toggle" type="button" :aria-label="t('selection')"
            aria-controls="selection-content" :aria-expanded="selectionExpanded" @click="selectionExpanded = !selectionExpanded">
            <IconChevronDown aria-hidden="true" />
          </button>
        </header>
        <div id="selection-content" class="selection-content">
          <p v-if="!selected.length" class="selection-empty">{{ t('selectionEmpty') }}</p>
          <template v-else>
            <ul class="selection-list">
              <li v-for="icon in selected" :key="icon.iconId">
                <span class="selection-thumb"><img :src="icon.imageUrl" alt="" loading="lazy" width="23" height="23"></span>
                <span class="selection-name" :title="description(icon) + ' · ' + icon.pack.version">
                  <strong>{{ icon.name }}</strong>
                  <small>{{ icon.pack.label.startsWith('tabler-') ? packName(icon.pack.label) : variant(icon) }}</small>
                </span>
                <div class="selection-actions">
                  <button type="button" class="icon-button" :aria-label="t('compare') + ' · ' + description(icon)"
                    :title="t('compare')" @click="comparison = icon"><IconEye aria-hidden="true" /></button>
                  <button type="button" class="icon-button" :aria-label="t('remove') + ' · ' + description(icon)"
                    :title="t('remove')" @click="toggle(icon)"><IconX aria-hidden="true" /></button>
                </div>
              </li>
            </ul>
            <div class="code-block">
              <div class="code-header"><IconCode aria-hidden="true" /> Kotlin</div>
              <textarea :aria-label="t('snippet')" wrap="soft" readonly :value="snippet"></textarea>
            </div>
            <div class="selection-footer">
              <button type="button" class="copy" @click="copy"><IconCopy aria-hidden="true" />{{ t('copy') }}</button>
              <p v-if="status" role="status">{{ t(status) }}</p>
            </div>
          </template>
        </div>
      </aside>
    </div>
    <RenderComparison v-if="comparison" :name="comparison.name" :pack="variant(comparison)"
      :directory="comparison.comparisonDir" @close="comparison = undefined" />
  </main>
</template>
