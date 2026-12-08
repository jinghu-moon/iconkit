<script setup lang="ts">
import { computed, nextTick, ref, useId } from 'vue'
import { IconCheck, IconChevronDown } from '@tabler/icons-vue'

const props = defineProps<{
  label: string
  options: { value: string; label: string }[]
  alignEnd?: boolean
}>()
const model = defineModel<string>({ required: true })
const id = useId()
const trigger = ref<HTMLButtonElement>()
const menu = ref<HTMLUListElement>()
const open = ref(false)
const activeIndex = ref(0)
const selectedIndex = computed(() => props.options.findIndex((option) => option.value === model.value))
const selectedLabel = computed(() => props.options[selectedIndex.value]?.label)
let search = ''
let lastKeyTime = 0

function optionId(index: number) {
  return id + '-option-' + index
}

function highlight(index: number) {
  activeIndex.value = index
  void nextTick(() => {
    const option = document.getElementById(optionId(activeIndex.value))
    if (!open.value || !menu.value || !option) return
    const optionBounds = option.getBoundingClientRect()
    const menuBounds = menu.value.getBoundingClientRect()
    if (optionBounds.top < menuBounds.top) menu.value.scrollTop += optionBounds.top - menuBounds.top
    if (optionBounds.bottom > menuBounds.bottom) menu.value.scrollTop += optionBounds.bottom - menuBounds.bottom
  })
}

function openMenu() {
  trigger.value?.focus()
  open.value = true
  highlight(Math.max(0, selectedIndex.value))
}

function closeMenu() {
  open.value = false
  search = ''
}

function select(index: number) {
  const option = props.options[index]
  if (option) model.value = option.value
  closeMenu()
}

function onKeydown(event: KeyboardEvent) {
  const last = props.options.length - 1
  switch (event.key) {
    case 'ArrowDown':
    case 'ArrowUp': {
      event.preventDefault()
      if (!open.value) {
        openMenu()
        return
      }
      const step = event.key === 'ArrowDown' ? 1 : -1
      highlight(Math.max(0, Math.min(last, activeIndex.value + step)))
      return
    }
    case 'Home':
    case 'End':
      event.preventDefault()
      if (!open.value) openMenu()
      highlight(event.key === 'Home' ? 0 : last)
      return
    case 'Enter':
    case ' ':
      event.preventDefault()
      if (open.value) select(activeIndex.value)
      else openMenu()
      return
    case 'Escape':
      if (open.value) {
        event.preventDefault()
        closeMenu()
      }
      return
  }

  if (event.key.length !== 1 || event.altKey || event.ctrlKey || event.metaKey || event.isComposing) return
  event.preventDefault()
  if (!open.value) openMenu()
  const letter = event.key.toLocaleLowerCase()
  const continuing = event.timeStamp - lastKeyTime < 700 && search.length > 0
  const repeat = continuing && [...search].every((character) => character === letter)
  search = continuing && !repeat ? search + letter : letter
  lastKeyTime = event.timeStamp

  const count = props.options.length
  const start = activeIndex.value + (search.length === 1 ? 1 : 0)
  for (let offset = 0; offset < count; offset++) {
    const index = (start + offset) % count
    if (props.options[index]?.label.toLocaleLowerCase().startsWith(search)) {
      highlight(index)
      break
    }
  }
}
</script>

<template>
  <div class="dropdown">
    <button
      ref="trigger"
      type="button"
      class="trigger"
      role="combobox"
      :aria-labelledby="id + '-label'"
      :aria-describedby="id + '-value'"
      :aria-controls="id + '-listbox'"
      :aria-expanded="open"
      :aria-activedescendant="open ? optionId(activeIndex) : undefined"
      @click="open ? closeMenu() : openMenu()"
      @keydown="onKeydown"
      @blur="closeMenu"
    >
      <span class="trigger-text">
        <span :id="id + '-label'" class="label">{{ label }}</span>
        <strong :id="id + '-value'">{{ selectedLabel }}</strong>
      </span>
      <IconChevronDown class="chevron" aria-hidden="true" />
    </button>
    <ul
      v-show="open"
      ref="menu"
      :id="id + '-listbox'"
      class="options"
      :class="{ 'align-end': alignEnd }"
      role="listbox"
      :aria-labelledby="id + '-label'"
      :aria-hidden="!open || undefined"
    >
      <li
        v-for="(option, index) in options"
        :id="optionId(index)"
        :key="option.value"
        role="option"
        :aria-selected="option.value === model"
        :class="{ active: index === activeIndex }"
        @mousedown.prevent
        @click="select(index)"
      >
        {{ option.label }}
        <IconCheck v-if="option.value === model" class="check" aria-hidden="true" />
      </li>
    </ul>
  </div>
</template>

<style scoped>
.dropdown {
  position: relative;
  min-width: 0;
}
.trigger {
  display: flex;
  width: 100%;
  min-height: 3rem;
  align-items: center;
  justify-content: space-between;
  gap: .5rem;
  padding: .35rem .65rem .35rem .75rem;
  border: 1px solid var(--line);
  border-radius: .75rem;
  background: var(--surface);
  text-align: start;
  transition: border-color var(--motion-fast);
}
.trigger:hover { border-color: var(--accent-border); }
.trigger[aria-expanded=true] { border-color: var(--accent); }
.trigger-text { display: grid; min-width: 0; gap: .1rem; }
.label { color: var(--muted); font-size: .67rem; line-height: 1.05; }
.trigger strong { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: .85rem; font-weight: 600; }
.chevron {
  flex: none;
  width: 1rem;
  height: 1rem;
  color: var(--accent);
  transition: transform var(--motion-enter) var(--ease-out);
}
.trigger[aria-expanded=true] .chevron { transform: rotate(180deg); }
.options {
  position: absolute;
  z-index: 2;
  inset: calc(100% + .45rem) auto auto 0;
  width: max-content;
  min-width: 100%;
  max-width: min(14rem, calc(100vw - 2rem));
  max-height: min(20rem, 45dvh);
  overflow: hidden auto;
  overscroll-behavior: contain;
  scrollbar-width: none;
  margin: 0;
  padding: .25rem;
  border: 1px solid var(--line);
  border-radius: .75rem;
  background: var(--surface);
  box-shadow: var(--shadow-popover);
  transform-origin: top center;
  animation: menu-in var(--motion-enter) var(--ease-out) both;
}
@keyframes menu-in {
  from { opacity: 0; transform: translateY(-4px) scale(.985); }
}
.options::-webkit-scrollbar { display: none; }
.options.align-end { inset-inline: auto 0; }
.options li {
  display: flex;
  min-height: 2.35rem;
  align-items: center;
  justify-content: space-between;
  gap: .5rem;
  padding: .35rem .65rem;
  border-radius: .35rem;
  font-size: .85rem;
  font-weight: 500;
  overflow-wrap: anywhere;
  cursor: pointer;
}
.options li[aria-selected=true] { color: var(--accent-strong); font-weight: 650; }
.options li:hover { background: var(--surface-subtle); }
.options li.active { background: var(--accent-soft); }
.check { width: 1rem; height: 1rem; flex: none; }
</style>
