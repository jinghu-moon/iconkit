<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { kotlinSnippet, matches, type CatalogIcon, type CatalogPack } from './catalog'

type Row = CatalogIcon & { pack: CatalogPack; imageUrl: string }
const rows = ref<Row[]>([])
const packs = ref<CatalogPack[]>([])
const errors = ref<string[]>([])
const query = ref('')
const packFilter = ref('')
const style = ref('')
const page = ref(0)
const selected = ref<Row[]>([])
const status = ref('')
const loading = ref(true)
const pageSize = 32

const styles = computed(() => [...new Set(rows.value.map((icon) => icon.style))].sort())
const filtered = computed(() => rows.value.filter((icon) =>
  (!packFilter.value || icon.pack.artifact === packFilter.value)
  && (!style.value || icon.style === style.value)
  && matches(icon, query.value),
))
const visible = computed(() => filtered.value.slice(page.value * pageSize, (page.value + 1) * pageSize))
const snippet = computed(() => kotlinSnippet(selected.value))
const lastPage = computed(() => Math.max(0, Math.ceil(filtered.value.length / pageSize) - 1))
watch([query, packFilter, style], () => { page.value = 0 })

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
      }))
    }))
    results.forEach((result, index) => {
      if (result.status === 'fulfilled') rows.value.push(...result.value)
      else {
        const pack = packs.value[index]!
        errors.value.push(pack.label + ' ' + pack.version + '. ' + String(result.reason))
      }
    })
  } catch (error) {
    errors.value.push(String(error))
  } finally {
    loading.value = false
  }
})

function toggle(icon: Row) {
  status.value = ''
  if (selected.value.some((item) => item.iconId === icon.iconId)) {
    selected.value = selected.value.filter((item) => item.iconId !== icon.iconId)
  } else {
    selected.value = [...selected.value, icon]
  }
}

async function copy() {
  try {
    await navigator.clipboard.writeText(snippet.value)
    status.value = 'Kotlin copied.'
  } catch {
    status.value = 'Clipboard unavailable. Select and copy the code below.'
  }
}
</script>

<template>
  <main>
    <header>
      <h1>IconKit Picker</h1>
      <div class="filters">
        <label class="search">Search icons<input v-model="query" type="search" placeholder="Search by name"></label>
        <label>Pack<select v-model="packFilter" aria-label="Pack"><option value="">All packs</option>
          <option v-for="pack in packs" :key="pack.artifact" :value="pack.artifact">{{ pack.label }}</option>
        </select></label>
        <label>Style<select v-model="style" aria-label="Style"><option value="">All styles</option>
          <option v-for="item in styles" :key="item">{{ item }}</option>
        </select></label>
      </div>
    </header>
    <p v-for="error in errors" :key="error" class="error" role="alert">{{ error }}</p>
    <div class="workspace">
      <section aria-label="Results">
        <p v-if="loading" role="status">Loading icon catalogs…</p>
        <p v-else-if="!packs.length && !errors.length">This configuration contains no IconKit packs.</p>
        <p v-else-if="!filtered.length">No matching icons.</p>
        <template v-else>
          <nav aria-label="Result pages">
            <span>{{ filtered.length.toLocaleString() }} icons</span>
            <div class="paging">
              <button :disabled="page === 0" @click="page--">Previous</button>
              <span>{{ page + 1 }} / {{ lastPage + 1 }}</span>
              <button :disabled="page === lastPage" @click="page++">Next</button>
            </div>
          </nav>
          <div class="grid">
            <button
              v-for="icon in visible" :key="icon.iconId" class="tile"
              :aria-pressed="selected.some((item) => item.iconId === icon.iconId)"
              :aria-label="icon.name + ' · ' + icon.pack.label + ' · ' + icon.style"
              @click="toggle(icon)"
            >
              <img :src="icon.imageUrl" alt="" loading="lazy" width="36" height="36">
              <strong>{{ icon.name }}</strong>
              <small>{{ icon.pack.label }}</small>
            </button>
          </div>
        </template>
      </section>
      <aside aria-label="Selection">
        <h2>Selection <span>{{ selected.length }}</span></h2>
        <p v-if="!selected.length">Select an icon to copy its Kotlin reference.</p>
        <template v-else>
          <ul>
            <li v-for="icon in selected" :key="icon.iconId">
              <span>{{ icon.name }} <small>{{ icon.pack.label }} {{ icon.pack.version }}</small></span>
              <button :aria-label="'Remove ' + icon.name" @click="toggle(icon)">Remove</button>
            </li>
          </ul>
          <button class="copy" @click="copy">Copy Kotlin</button>
          <p v-if="status" role="status">{{ status }}</p>
          <textarea aria-label="Kotlin imports and references" readonly :value="snippet"></textarea>
        </template>
      </aside>
    </div>
  </main>
</template>

<style>
:root { font-family: Inter, system-ui, sans-serif; color: #192437; background: #f4f6fa; }
* { box-sizing: border-box; }
body { margin: 0; }
main { max-width: 1400px; margin: auto; padding: clamp(1rem, 4vw, 3rem); }
h1 { margin: 0 0 1.25rem; font-size: clamp(1.5rem, 3vw, 2rem); letter-spacing: -.035em; }
h2 { margin: 0 0 1rem; font-size: 1.1rem; }
h2 span { color: #405475; margin-left: .4rem; }
.filters { display: flex; gap: .75rem; flex-wrap: wrap; }
label { display: grid; min-width: 9rem; gap: .3rem; font-size: .875rem; font-weight: 600; }
.search { flex: 1 1 20rem; }
input, select, button, textarea { font: inherit; border: 1px solid #c9d4e3; border-radius: .55rem; color: inherit; background: #fff; }
input, select, button { min-height: 2.5rem; padding: .45rem .75rem; }
button { cursor: pointer; }
button:disabled { opacity: .5; cursor: default; }
:focus-visible { outline: 3px solid #3166d1; outline-offset: 2px; }
.workspace { display: grid; grid-template-columns: minmax(0, 1fr) minmax(16rem, 22rem); gap: 1.25rem; align-items: start; margin-top: 1.25rem; }
section { min-width: 0; }
nav, .paging { display: flex; align-items: center; gap: .65rem; }
nav { justify-content: space-between; margin-bottom: .75rem; }
.grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(8rem, 1fr)); gap: .6rem; }
.tile { display: grid; justify-items: center; align-content: center; gap: .35rem; min-height: 7rem; overflow-wrap: anywhere; }
.tile img { object-fit: contain; }
.tile[aria-pressed=true] { background: #e5edff; border-color: #356ad2; }
.tile strong { font-size: .82rem; }
small { color: #46536a; }
aside { background: #fff; padding: 1rem; border: 1px solid #d9e0eb; border-radius: .75rem; }
aside p { color: #46536a; }
ul { padding: 0; list-style: none; }
li { display: flex; justify-content: space-between; gap: .5rem; padding: .4rem 0; font-size: .875rem; }
li small { display: block; }
.copy { background: #244eaa; color: white; }
textarea { width: 100%; min-height: 12rem; margin-top: .75rem; padding: .6rem; font-family: ui-monospace, monospace; font-size: .8rem; }
.error { padding: .75rem; background: #fce9e7; color: #8e241e; border-radius: .5rem; }
@media (max-width: 720px) {
  .workspace { grid-template-columns: 1fr; }
  aside { grid-row: 1; }
}
</style>
