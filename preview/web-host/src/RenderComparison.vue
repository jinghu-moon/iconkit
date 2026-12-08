<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { IconChartDots, IconLayersIntersect, IconLayoutColumns, IconX } from '@tabler/icons-vue'
import { evidenceError, locale, number, t } from './i18n'

const props = defineProps<{ name: string; pack: string; directory: string }>()
const emit = defineEmits<{ close: [] }>()

type Report = {
  width: number
  height: number
  diffRatio: number
  differentPixels: number
  status: 'pass' | 'warn' | 'fail'
  environment: string
  scale: number
  samplesPerAxis: number
}

const modes = [
  { value: 'side', icon: IconLayoutColumns },
  { value: 'overlay', icon: IconLayersIntersect },
  { value: 'heatmap', icon: IconChartDots },
] as const
const dialog = ref<HTMLDialogElement>()
const mode = ref<(typeof modes)[number]['value']>('side')
const opacity = ref(50)
const pending = ref(true)
const error = ref<'incompleteEvidence' | 'mismatchedImages' | 'failedImages' | 'comparisonUnavailable'>()
const unavailable = ref<{ detail: string }>()
const report = ref<Report>()
const reference = ref<HTMLImageElement>()
const compose = ref<HTMLImageElement>()
const heatmap = ref<HTMLCanvasElement>()
const heatmapError = ref(false)
const controller = new AbortController()
const formatRatio = computed(() => new Intl.NumberFormat(locale.value, { style: 'percent', maximumFractionDigits: 5 }))
const imageStyle = computed(() => report.value ? {
  aspectRatio: report.value.width + ' / ' + report.value.height,
  maxWidth: Math.min(560, 320 * report.value.width / report.value.height) + 'px',
} : {})

function loadImage(name: string) {
  const image = new Image()
  image.src = props.directory + name + '.png'
  return image.decode().then(() => image)
}

onMounted(async () => {
  dialog.value?.showModal()
  try {
    const response = await fetch(props.directory + 'result.json', { signal: controller.signal })
    const result = await response.json()
    if (!response.ok) {
      unavailable.value = { detail: typeof result.error === 'string' ? result.error : '' }
      return
    }
    if (!Number.isInteger(result.width) || !Number.isInteger(result.height)
      || result.width < 1 || result.height < 1 || result.width > 4096 || result.height > 4096
      || !Number.isFinite(result.diffRatio) || !Number.isInteger(result.differentPixels)
      || !['pass', 'warn', 'fail'].includes(result.status)) {
      error.value = 'incompleteEvidence'
      return
    }
    const [originalImage, generatedImage] = await Promise.all([loadImage('reference'), loadImage('compose')])
    if ([originalImage, generatedImage].some((image) => image.naturalWidth !== result.width || image.naturalHeight !== result.height)) {
      error.value = 'mismatchedImages'
      return
    }
    if (controller.signal.aborted) return
    reference.value = originalImage
    compose.value = generatedImage
    report.value = result
  } catch (reason) {
    if (!controller.signal.aborted) {
      error.value = reason instanceof DOMException ? 'failedImages' : 'comparisonUnavailable'
    }
  } finally {
    pending.value = false
  }
})
onUnmounted(() => controller.abort())

watch(heatmap, (canvas) => {
  if (!canvas || !reference.value || !compose.value) return
  try {
    const { width, height } = canvas
    const context = canvas.getContext('2d', { willReadFrequently: true })
    if (!context) throw new Error('Canvas unavailable')
    context.drawImage(reference.value, 0, 0)
    const baseline = context.getImageData(0, 0, width, height)
    context.clearRect(0, 0, width, height)
    context.drawImage(compose.value, 0, 0)
    const actual = context.getImageData(0, 0, width, height)
    const output = context.createImageData(width, height)
    for (let pixel = 0; pixel < output.data.length; pixel += 4) {
      const delta = Math.max(
        Math.abs(baseline.data[pixel]! - actual.data[pixel]!),
        Math.abs(baseline.data[pixel + 1]! - actual.data[pixel + 1]!),
        Math.abs(baseline.data[pixel + 2]! - actual.data[pixel + 2]!),
      )
      const dim = 18 + Math.round(
        (baseline.data[pixel]! * .21 + baseline.data[pixel + 1]! * .72 + baseline.data[pixel + 2]! * .07) * .25,
      )
      output.data[pixel] = delta > 12 ? 255 : delta > 0 ? 65 : dim
      output.data[pixel + 1] = delta > 12 ? Math.max(0, 184 - (delta - 13) * 2) : delta > 0 ? 86 + delta * 8 : dim
      output.data[pixel + 2] = delta > 12 ? 40 : delta > 0 ? 235 : dim
      output.data[pixel + 3] = 255
    }
    context.putImageData(output, 0, 0)
    heatmapError.value = false
  } catch {
    heatmapError.value = true
  }
}, { flush: 'post' })
</script>

<template>
  <dialog ref="dialog" aria-labelledby="comparison-title" @close="emit('close')">
    <header class="comparison-header">
      <div>
        <h2 id="comparison-title">{{ name }}</h2>
        <small>{{ pack }} · {{ t('comparison') }}</small>
      </div>
      <button type="button" class="icon-button" :aria-label="t('close')" :title="t('close')" autofocus @click="dialog?.close()">
        <IconX aria-hidden="true" />
      </button>
    </header>
    <p v-if="pending" role="status">{{ t('evidenceLoading') }}</p>
    <p v-else-if="unavailable" role="alert">{{ evidenceError(unavailable.detail) }}</p>
    <p v-else-if="error" role="alert">{{ t(error) }}</p>
    <template v-else-if="report">
      <div class="metrics" :aria-label="t('report')">
        <strong :data-status="report.status">{{ t(report.status) }}</strong>
        <span>{{ formatRatio.format(report.diffRatio) }} · {{ t('pixelCount', { changed: number(report.differentPixels), total: number(report.width * report.height) }) }}</span>
        <small>{{ number(report.width) }} × {{ number(report.height) }} · {{ report.scale }}× · {{ t('sampling', { samples: number(report.samplesPerAxis) }) }} · {{ report.environment }}</small>
      </div>
      <div class="modes" :aria-label="t('view')" role="group">
        <button v-for="item in modes" :key="item.value" type="button" :aria-pressed="mode === item.value" @click="mode = item.value">
          <component :is="item.icon" aria-hidden="true" />{{ t(item.value) }}
        </button>
      </div>
      <div v-if="mode === 'side'" class="side-by-side">
        <figure>
          <figcaption>{{ t('source') }} · resvg</figcaption>
          <img class="frame" :style="imageStyle" :src="reference?.src" :alt="t('sourceImage')">
        </figure>
        <figure>
          <figcaption>{{ t('generated') }} · {{ t('compose') }}</figcaption>
          <img class="frame" :style="imageStyle" :src="compose?.src" :alt="t('generatedImage')">
        </figure>
      </div>
      <div v-else-if="mode === 'overlay'" class="single-view">
        <div class="frame overlay" :style="imageStyle">
          <img :src="reference?.src" :alt="t('sourceImage')">
          <img :src="compose?.src" :style="{ opacity: opacity / 100 }" :alt="t('overlayImage')">
        </div>
        <label class="opacity">
          <span>{{ t('opacity') }} · {{ opacity }}%</span>
          <input v-model.number="opacity" type="range" min="0" max="100" :aria-label="t('opacity')">
          <span class="endpoints"><span>{{ t('source') }}</span><span>{{ t('compose') }}</span></span>
        </label>
      </div>
      <div v-else class="single-view">
        <p v-if="heatmapError" role="alert">{{ t('failedHeatmap') }}</p>
        <canvas ref="heatmap" class="frame" :style="imageStyle" :width="report.width" :height="report.height"
          role="img" :aria-label="t('heatmapImage')"></canvas>
        <div class="legend">
          <span>{{ t('difference') }}</span>
          <span><i class="blue"></i> 1–12</span>
          <span><i class="warm"></i> ≥13 · {{ t('threshold') }}</span>
        </div>
      </div>
    </template>
  </dialog>
</template>

<style scoped>
dialog {
  width: min(52rem, calc(100% - 2rem));
  max-height: calc(100dvh - 2rem);
  overflow: auto;
  padding: clamp(1rem, 3vw, 1.75rem);
  color: inherit;
  border: 1px solid var(--line);
  border-radius: 1rem;
  background: var(--surface);
  box-shadow: 0 16px 48px #15233833;
}
dialog[open] { animation: dialog-in var(--motion-enter) var(--ease-out) both; }
dialog::backdrop { background: #13223866; }
dialog[open]::backdrop { animation: backdrop-in var(--motion-enter) var(--ease-out) both; }
@keyframes dialog-in {
  from { opacity: 0; transform: translateY(7px) scale(.99); }
}
@keyframes backdrop-in {
  from { opacity: 0; }
}
.comparison-header { display: flex; align-items: start; justify-content: space-between; gap: .75rem; }
.comparison-header h2 { margin: 0 0 .2rem; font-family: var(--display); font-size: 1.5rem; overflow-wrap: anywhere; }
.comparison-header small, .metrics small { color: var(--muted); }
.metrics { display: flex; flex-wrap: wrap; align-items: center; gap: .45rem .65rem; margin: 1.1rem 0; }
.metrics strong { padding: .25rem .45rem; border-radius: .35rem; color: #17552e; background: #e8f7ec; font-size: .75rem; }
.metrics [data-status=warn] { color: #895700; background: #fff4df; }
.metrics [data-status=fail] { color: #98302b; background: #ffefe9; }
.metrics small { flex-basis: 100%; }
.modes { display: flex; flex-wrap: wrap; gap: .3rem; width: fit-content; max-width: 100%; margin-bottom: 1rem; padding: .25rem; border: 1px solid var(--line); border-radius: .65rem; background: var(--surface-subtle); }
.modes button { display: flex; min-height: 2.15rem; align-items: center; gap: .35rem; padding: .3rem .55rem; border: 0; border-radius: .45rem; background: transparent; font-size: .83rem; transition: background var(--motion-fast), color var(--motion-fast); }
.modes button svg { width: 1rem; height: 1rem; }
.modes button:hover { background: var(--surface); }
.modes button[aria-pressed=true] { color: var(--accent-strong); background: var(--accent-soft); }
.side-by-side { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: .65rem; }
figure { margin: 0; display: grid; align-content: end; justify-items: center; gap: .5rem; }
figcaption { font-size: .85rem; text-align: center; }
.frame { display: block; width: 100%; height: auto; background: #303030; border-radius: .5rem; image-rendering: pixelated; }
.single-view { display: grid; justify-items: center; gap: .75rem; }
.overlay { display: grid; overflow: hidden; }
.overlay img { display: block; width: 100%; grid-area: 1 / 1; }
.opacity { display: grid; gap: .3rem; width: min(100%, 24rem); font-size: .85rem; }
.opacity input { width: 100%; padding: 0; min-height: 1.5rem; accent-color: var(--accent); }
.endpoints, .legend { display: flex; flex-wrap: wrap; gap: .5rem; justify-content: space-between; font-size: .8rem; }
.legend span { display: flex; align-items: center; gap: .3rem; }
.legend i { width: .8rem; height: .8rem; border-radius: .2rem; }
.blue { background: #419ceb; }
.warm { background: #ff8b28; }
</style>
