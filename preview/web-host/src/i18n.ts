import { ref, watchEffect } from 'vue'

const en = {
  title: 'IconKit Picker',
  brand: 'IconKit',
  language: 'Language',
  heading: 'Icon browser',
  search: 'Search icons',
  searchPlaceholder: 'Search by icon name',
  clearSearch: 'Clear search',
  pack: 'Pack',
  style: 'Style',
  allPacks: 'All packs',
  allStyles: 'All styles',
  packTablerOutline: 'Tabler Outline',
  packTablerFilled: 'Tabler Filled',
  styleOutline: 'Outline',
  styleFilled: 'Filled',
  styleFlat: 'Flat',
  styleDuotone: 'Duotone',
  results: 'Results',
  resultCount: '{count} icons',
  oneResult: '{count} icon',
  pages: 'Result pages',
  pagePosition: 'Page {current} of {total}',
  previous: 'Previous',
  next: 'Next',
  loading: 'Loading icon catalogs…',
  noPacks: 'This configuration contains no IconKit packs.',
  noResults: 'No matching icons.',
  catalogError: 'Could not load the catalog.',
  selection: 'Selection',
  selectionEmpty: 'Select an icon to compare renders or copy its Kotlin reference.',
  compare: 'Compare renders',
  remove: 'Remove',
  copy: 'Copy Kotlin',
  copied: 'Kotlin copied.',
  copyFailed: 'Clipboard unavailable. Select and copy the code below.',
  snippet: 'Kotlin imports and references',
  comparison: 'Render comparison',
  close: 'Close',
  evidenceLoading: 'Loading render evidence…',
  report: 'Pixel report',
  pixelCount: '{changed} / {total} pixels',
  sampling: '{samples} samples per axis',
  view: 'Comparison view',
  side: 'Side by side',
  overlay: 'Onion skin',
  heatmap: 'Heatmap',
  source: 'Source SVG',
  sourceImage: 'Source SVG render',
  compose: 'Android Compose',
  generated: 'Generated icon',
  generatedImage: 'Generated Android Compose render',
  overlayImage: 'Android Compose overlay',
  opacity: 'Compose opacity',
  heatmapImage: 'Pixel difference heatmap',
  difference: 'Maximum RGB channel difference',
  threshold: 'counted by regression',
  pass: 'PASS',
  warn: 'WARN',
  fail: 'FAIL',
  comparisonUnavailable: 'Comparison is unavailable.',
  missingEvidence: 'No matching pixel report was found for this icon.',
  unconfiguredEvidence: 'No local pixel report directory configured for this pack.',
  staleEvidence: 'The available pixel report is for a different source revision.',
  unidentifiedEvidence: 'This catalog does not identify the source for this comparison.',
  incompleteEvidence: 'The pixel report is incomplete.',
  mismatchedImages: 'The render dimensions differ from the pixel report.',
  failedImages: 'Could not load both render images.',
  failedHeatmap: 'Could not draw the heatmap.',
}

type Key = keyof typeof en
export type Locale = 'en' | 'zh-CN'

const zh: Record<Key, string> = {
  title: 'IconKit 图标选择器',
  brand: 'IconKit',
  language: '界面语言',
  heading: '图标浏览器',
  search: '搜索图标',
  searchPlaceholder: '按图标名称搜索',
  clearSearch: '清空搜索',
  pack: '图标包',
  style: '样式',
  allPacks: '全部图标包',
  allStyles: '全部样式',
  packTablerOutline: 'Tabler 线框',
  packTablerFilled: 'Tabler 填充',
  styleOutline: '线框',
  styleFilled: '填充',
  styleFlat: '平面',
  styleDuotone: '双色',
  results: '搜索结果',
  resultCount: '{count} 枚图标',
  oneResult: '{count} 枚图标',
  pages: '结果分页',
  pagePosition: '第 {current} 页，共 {total} 页',
  previous: '上一页',
  next: '下一页',
  loading: '正在加载图标目录…',
  noPacks: '当前配置未引入 IconKit 图标包。',
  noResults: '找不到匹配的图标。',
  catalogError: '无法加载图标目录。',
  selection: '已选图标',
  selectionEmpty: '选中图标后，可以对比渲染效果或复制 Kotlin 引用。',
  compare: '对比渲染',
  remove: '移除',
  copy: '复制 Kotlin',
  copied: '已复制 Kotlin 引用。',
  copyFailed: '剪贴板不可用，请选中下方代码手动复制。',
  snippet: 'Kotlin 导入与引用',
  comparison: '渲染对比',
  close: '关闭',
  evidenceLoading: '正在加载渲染报告…',
  report: '像素回归报告',
  pixelCount: '{changed} / {total} 个像素',
  sampling: '每轴 {samples} 个采样点',
  view: '对比视图',
  side: '并排对比',
  overlay: '洋葱叠图',
  heatmap: '差异热力图',
  source: '原始 SVG',
  sourceImage: '原始 SVG 渲染图',
  compose: 'Android Compose',
  generated: '转换后图标',
  generatedImage: '转换后 Android Compose 渲染图',
  overlayImage: 'Android Compose 叠图',
  opacity: 'Compose 不透明度',
  heatmapImage: '像素差异热力图',
  difference: 'RGB 最大通道差',
  threshold: '计入回归',
  pass: '通过',
  warn: '有差异',
  fail: '未通过',
  comparisonUnavailable: '无法打开渲染对比。',
  missingEvidence: '没有找到这枚图标对应的像素报告。',
  unconfiguredEvidence: '这个图标包尚未配置本地像素报告目录。',
  staleEvidence: '现有像素报告对应的是另一版源图标。',
  unidentifiedEvidence: '当前目录缺少对比所需的源图标标识。',
  incompleteEvidence: '像素报告内容不完整。',
  mismatchedImages: '渲染图尺寸与像素报告不一致。',
  failedImages: '无法加载两张渲染图。',
  failedHeatmap: '无法绘制热力图。',
}

const storageKey = 'iconkit-picker-locale'
const messages = { en, 'zh-CN': zh }

function initialLocale(): Locale {
  try {
    const stored = localStorage.getItem(storageKey)
    if (stored === 'en' || stored === 'zh-CN') return stored
  } catch {
    // The browser may block access to storage.
  }
  return /^zh\b/i.test(navigator.language) ? 'zh-CN' : 'en'
}

export const locale = ref<Locale>(initialLocale())

watchEffect(() => {
  document.documentElement.lang = locale.value
  document.title = t('title')
  try {
    localStorage.setItem(storageKey, locale.value)
  } catch {
    // The current page can still switch languages.
  }
})

export function t(key: Key, values: Record<string, string> = {}): string {
  return messages[locale.value][key].replace(/\{(\w+)\}/g, (_, name: string) => values[name] ?? '')
}

export function number(value: number): string {
  return value.toLocaleString(locale.value)
}

export function resultCount(value: number): string {
  return t(value === 1 ? 'oneResult' : 'resultCount', { count: number(value) })
}

const packKeys: Record<string, Key> = {
  'tabler-outline': 'packTablerOutline',
  'tabler-filled': 'packTablerFilled',
}
const packNames: Record<string, string> = {
  custom: 'Custom',
  devicon: 'Devicon',
  'flag-icons-1x1': 'Flag Icons 1:1',
  'flag-icons-4x3': 'Flag Icons 4:3',
  'lobe-icons': 'Lobe Icons',
  lucide: 'Lucide',
  'phosphor-bold': 'Phosphor Bold',
  'phosphor-duotone': 'Phosphor Duotone',
  'phosphor-fill': 'Phosphor Fill',
  'phosphor-light': 'Phosphor Light',
  'phosphor-regular': 'Phosphor Regular',
  'phosphor-thin': 'Phosphor Thin',
  thesvg: 'theSVG',
}

export function packName(label: string): string {
  const key = packKeys[label]
  return key ? t(key) : packNames[label] ?? label
}

export function libraryName(label: string): string {
  if (label.startsWith('tabler-')) return 'Tabler'
  if (label.startsWith('phosphor-')) return 'Phosphor'
  if (label.startsWith('flag-icons-')) return 'Flag Icons'
  return packName(label)
}

const styleKeys: Record<string, Key> = {
  outline: 'styleOutline', filled: 'styleFilled', flat: 'styleFlat', duotone: 'styleDuotone',
}

export function styleName(style: string): string {
  const key = styleKeys[style]
  return key ? t(key) : style
}

export function evidenceError(detail: string): string {
  const keys = ['missingEvidence', 'unconfiguredEvidence', 'staleEvidence', 'unidentifiedEvidence'] as const
  const key = keys.find((item) => detail.endsWith(en[item]))
  return t(key ?? 'comparisonUnavailable')
}
