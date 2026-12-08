# IconKit 架构设计文档

| **项目**       | **说明**                                                     |
| -------------- | ------------------------------------------------------------ |
| **项目名称**   | IconKit（跨项目 Kotlin / Compose 矢量图标库与验收平台）      |
| **文档版本**   | v1.9                                                         |
| **GitHub 仓库** | [jinghu-moon/iconkit](https://github.com/jinghu-moon/iconkit) |
| **Maven group** | `io.github.jinghu-moon`（计划发布命名空间）                  |
| **项目许可证** | [MIT](../LICENSE)（IconKit 自有代码，版权署名 `jinghu-moon`） |
| **目标平台**   | Android（Jetpack Compose） |
| **核心技术栈** | Kotlin、Jetpack Compose、Android Gradle Plugin、Gradle Kotlin DSL、Rust（`usvg` / `resvg`） |
| **规划图标源** | Tabler Icons、Custom（自绘）、lucide-icons、Phosphor Icons、Lobe Icons、devicons/devicon、theSVG、flag-icons |

## 1. 背景与设计原则

本项目旨在构建一套可跨 Android 项目复用的图标基础设施，解决手动管理 SVG 效率低、多图标库风格与规范不统一、自绘图标与官方库难以协同，以及 SVG 转 Compose 渲染存在静默差异的问题。

### 核心设计原则

1. **构建期重型、运行期零负担：** 将 Rust（`usvg`）严格限制在开发机与 CI 的构建期。最终交付给 Android 业务项目的产物为 **100% 纯 Kotlin `ImageVector` 代码**，零 NDK、零 JNI、零 `.so` 动态库、零 XML 资源膨胀。
2. **与上游同步、自绘受控**。第三方图标包从上游正式版本同步，保留来源和许可证，可按 `icons.lock` 重建。自绘资产由私有来源管理，在本地挂载到 `assets/custom/`。业务侧可通过别名选择自绘覆盖版本。
3. **单一事实来源（SSOT）**。图标库由 `icons.toml` 声明。Rust 生成器从同一组资产和配置增量产出 `.kt`、`manifest.json`、Android 调试索引和网页选图目录，使图标代码、选图和验收使用同一收录结果。
4. **Fail-Fast（快速失败）：** 遇到 `ImageVector` 不支持的 SVG 特性（滤镜、遮罩、SMIL 动画、未转曲文字等）或命名冲突时，构建期直接报错中断，绝不静默丢弃视觉效果。
5. **按图标裁剪。** 每枚图标通过独立 Kotlin 属性引用。业务 App 的 release 开启 R8 后，未被代码引用、且未被保留规则或其他入口保留的图标代码可从最终 APK/AAB 裁除。全量索引由开发工具提供。

## 2. 总体架构与数据流

```mermaid
flowchart TD
    subgraph Assets["1. 资产与配置层"]
        Config["icons.toml / icons.lock"]
        Upstream["assets/upstream/<br/>Tabler / Lucide / Phosphor / Lobe<br/>Devicon / theSVG / flag-icons"]
        Custom["私有自绘 SVG 资产<br/>assets/custom/{outline, filled, overrides}"]
    end

    subgraph Pipeline["2. 构建期管线 (tools/icon-gen · Rust CLI)"]
        Precheck["原始 XML 预检<br/>拦截动画、文字等不支持特性"]
        Usvg["usvg 解析与拍平<br/>CSS / use / transform / 圆弧"]
        Validate["AST Fail-Fast 校验<br/>滤镜 / 遮罩 / 文字 / 描边规范"]
        Optimize["优化与拆分<br/>路径合并 / H·V 简写 / 64KB 拆分"]
        Precheck --> Usvg --> Validate --> Optimize
    end

    subgraph Libraries["3. Android Kotlin 图标库"]
        Core["kit-core<br/>KitIcons / DSL / ColorIcon"]
        Mods["独立图标子模块<br/>kit-tabler-* / kit-custom / kit-lucide<br/>kit-phosphor-* / kit-lobe-icons<br/>kit-devicon / kit-thesvg / kit-flag-icons-*"]
        Core --- Mods
    end

    subgraph Meta["4. 选图与回归产物"]
        Manifest["manifest.json<br/>来源 + 元数据 + diffRatio"]
        Registry["调试索引<br/>ID -> ImageVector"]
        RefPng["resvg 基准 PNG<br/>CI 回归用"]
        Catalog["版本化选图目录<br/>完整索引与独立缩略图"]
    end

    subgraph Targets["5. 消费端与验收台"]
        Android["Android 业务项目<br/>R8 按需裁剪交付"]
        Picker["业务工程 Gradle 选图任务<br/>本地浏览器"]
        Sample["内部 Android 示例<br/>图标预览与回归报告"]
        CI["CI 像素回归<br/>resvg vs Android Compose"]
    end

    Config --> Precheck
    Upstream --> Precheck
    Custom --> Precheck

    Optimize --> Mods
    Optimize --> Manifest
    Optimize --> Registry
    Optimize -. "--render-ref" .-> RefPng

    Mods -- "AAR" --> Android
    Android -- "已解析的 pack 和版本" --> Picker
    Manifest --> Catalog
    Catalog --> Picker
    Mods --> Sample
    Registry --> Sample
    Manifest --> Sample
    RefPng --> CI
    Mods --> CI
    CI -. "回填 diffRatio" .-> Manifest
```

## 3. 图标库清单与分批次接入规划

8 个图标库按 **「复杂度递增、先单色后多色/渐变、先标准画布后异形/超大路径」** 的顺序分为 **3 个批次** 接入，每个批次同步验证生成器的一类核心能力。

| **批次**            | **图标库**           | **类别**          | **开源协议** | **色彩与风格形态**                                           | **核心工程验证点**                                        |
| ------------------- | -------------------- | ----------------- | ------------ | ------------------------------------------------------------ | --------------------------------------------------------- |
| **Batch 1**（MVP）  | **Tabler Icons**     | 通用 UI           | MIT          | 单色，`outline` / `filled`（`24×24`）                        | 基础 `usvg → ImageVector` 管线、透明占位框清理、动态线宽  |
| **Batch 1**（MVP）  | **Custom**           | 自绘资产          | 自有         | 单色，`outline` / `filled` 两种样式，支持 `24×24` 与 `48×24` | 分样式校验、同名变体、非正方形 `viewBox`、显式覆盖       |
| **Batch 2**（通用） | **lucide-icons**     | 通用 UI           | ISC，Feather 来源图标为 MIT | 单色，`outline`（`24×24`）                    | 多库配置解耦、命名空间隔离                                |
| **Batch 2**（通用） | **Phosphor Icons**   | 通用 UI           | MIT          | 单色 / 双色，6 字重（`thin` / `light` / `regular` / `bold` / `fill` / `duotone`） | 按字重拆分子模块、`duotone` 单层 `fillAlpha = 0.2f` 放行  |
| **Batch 3**（多色） | **Lobe Icons**       | AI / 大模型 Logo  | MIT          | 单色（`mono`）+ 多色（`color`，含渐变）                      | 线性/径向渐变（`Brush`）映射、排除含文字排版的组合版      |
| **Batch 3**（多色） | **devicons/devicon** | 开发技术栈 Logo   | MIT          | 多色 / 单色（`original` / `plain` / `line`）                 | 多变体筛选规则、多路径颜色与渐变还原                      |
| **Batch 3**（多色） | **theSVG**           | 通用品牌 / 云架构 | 按资产核对  | 多色 / 单色（含品牌与云架构图标）                            | 大规模多色图标处理、逐图标授权核对、渐进式按需收录        |
| **Batch 3**（多色） | **flag-icons**       | 国家/地区旗帜     | MIT          | 多色，`4:3`（`640×480`）与 `1:1`（`512×512`）                | `4:3` 异形比例、`clipPath` 支持、复杂国徽超大路径自动拆分 |

## 4. 仓库与模块目录设计

图标 pack 和 `kit-core` 使用 `com.android.library`，按 Android release 变体发布 AAR。内部示例使用 `com.android.application`。使用 Jetpack Compose Runtime、UI 和 Foundation，Compose 编译器插件版本与 Kotlin 对齐。生成的 Kotlin 放入 Gradle 托管的 Android 源码目录。

**工具链策略。** 首版开发基线采用 Kotlin `2.5.0`，Compose 编译器插件 `org.jetbrains.kotlin.plugin.compose` 同步采用 `2.5.0`。Jetpack Compose 库版本单独选定。各工具优先选用能组成兼容组合的最新稳定版本。消费项目可以升级 Kotlin、AGP 和 Gradle 接入。后续工具链升级通过同一套验收后再固定具体版本。 [Kotlin 2.5.0 发布记录](https://github.com/JetBrains/kotlin/releases/tag/v2.5.0) · [Kotlin Gradle 插件兼容表](https://kotlinlang.org/docs/gradle-configure-project.html#apply-the-plugin) · [Compose 编译器配置](https://developer.android.com/develop/ui/compose/compiler)

**Phase 0 定版条件。** 选择与 AGP、Gradle 兼容的构建 JDK，并对齐 Java 和 Kotlin 的 JVM 字节码目标。仓库外 Android App 使用计划支持的工具链，从本地 Maven 按坐标解析最小 AAR，编译并渲染一枚图标，完成启用 R8 的 release 构建。另用真实 Compose 截图验证截图工具。通过后将具体版本写入 Gradle Wrapper、版本目录及工具链记录。库的 `minSdk` 与下游 `compileSdk` 下限通过依赖解析和 AAR 元数据验证。

```text
IconKit/
├── LICENSE                           # IconKit 自有代码采用 MIT
├── LICENSES/                         # 按 pack 保存上游许可证和版权声明
├── THIRD_PARTY_NOTICES.md             # 第三方来源、版权和商标说明
├── docs/
│   ├── 01-iconkit-architecture-design.md
│   └── 02-iconkit-tdd-implementation-tasks.md
├── scripts/
│   ├── sync-upstream.ps1              # PowerShell 7 按图标库同步上游
│   └── strip-svg-class.ps1            # 可手动运行的 SVG 清理工具
├── icons.toml                        # 图标库声明式总配置
├── icons.lock                        # 记录验收通过的上游版本、提交与资产校验和
├── settings.gradle.kts
├── build.gradle.kts
├── assets/                           # 原始 SVG 源文件
│   ├── custom/                       # 私有资产挂载点: outline/ filled/ overrides/
│   └── upstream/                     # Git 忽略的上游检出
│       ├── tabler/icons/             # outline/ 与 filled/
│       ├── lucide/icons/
│       ├── phosphor/assets/           # 按字重分子目录
│       ├── lobe-icons/packages/static-svg/icons/
│       ├── devicon/icons/
│       ├── thesvg/public/icons/
│       └── flag-icons/flags/          # 4x3/ 与 1x1/
├── tools/
│   └── icon-gen/                     # Rust CLI 生成器
│       ├── Cargo.toml
│       └── src/
│           ├── main.rs               # 入口与 CLI 参数解析（支持 --pack 局部生成）
│           ├── config.rs             # icons.toml 解析
│           ├── validator.rs          # 静态 Lint 与 Fail-Fast 校验
│           ├── optimizer.rs          # 路径合并、H/V 简写、精度截断、超大路径拆分
│           ├── gradient.rs           # usvg Linear/RadialGradient -> Compose Brush
│           ├── codegen_kt.rs         # Kotlin ImageVector 与 Registry 生成
│           └── manifest.rs           # manifest.json 生成
├── modules/
│   ├── kit-core/                     # 公共入口 KitIcons、DSL 辅助函数、ColorIcon
│   ├── kit-tabler-outline/           # [Batch 1]
│   ├── kit-tabler-filled/            # [Batch 1]
│   ├── kit-custom/                   # [Batch 1] 本地与私有 Maven
│   ├── kit-lucide/                   # [Batch 2]
│   ├── kit-phosphor-regular/         # [Batch 2] 其余字重按需启用同级子模块
│   ├── kit-phosphor-bold/            # [Batch 2]
│   ├── kit-phosphor-fill/            # [Batch 2]
│   ├── kit-phosphor-duotone/         # [Batch 2]
│   ├── kit-lobe-icons/               # [Batch 3]
│   ├── kit-devicon/                  # [Batch 3]
│   ├── kit-thesvg/                   # [Batch 3]
│   ├── kit-flag-icons-4x3/           # [Batch 3]
│   ├── kit-flag-icons-1x1/           # [Batch 3]
│   └── kit-animated/                 # [扩展位] 纯 Compose 微交互动画封装
├── gradle-plugins/
│   └── iconkit-picker/               # 业务项目的选图 Gradle 插件
├── preview/
│   └── web-host/                     # 本地选图页的 Vue 源码
├── sample/                           # 内部 Android Compose 示例与调试索引
└── regression/
    └── pixel-diff/                   # resvg 基准图 vs Android Compose 像素回归
```

## 5. 声明式配置规范 (`icons.toml`)

通过 `enabled = true | false` 控制分批次接入，构建仅生成已启用的 pack。

公开构建使用获准发布的 pack。自绘 pack 可在本地或内部验收配置中启用，私有 SVG 和生成物留在内部环境。公开仓库中的自绘回归测试使用自建且可公开的 fixture。

`license` 描述 pack 的许可信息。`ISC AND MIT` 表示 Lucide 全包同时含有 ISC 和 Feather 来源的 MIT 图标。`per-asset` 表示按图标记录来源、许可证及对应声明，适用于 theSVG。

Custom 在同一个 pack 内递归扫描 `source` 和 `filled_source`，分别归入 `outline` 与 `filled`。Custom 的 Compose 默认尺寸与 viewport 以 SVG 的 `viewBox` 为准，画布换算见 §6.3。尺寸子目录可用于组织文件。`default_stroke_width`、`allow_dynamic_stroke` 和 `strict_stroke_lint` 作用于 Custom 的 outline 样式。

```toml
[global]
root_object = "KitIcons"
core_package = "com.iconkit.core"
float_precision = 3                   # 保留 3 位小数，避免吞掉 0.01 微偏移
max_commands_per_method = 400         # 超过此指令数自动拆分 helper，防 JVM 64KB 上限
manifest_output = "build/generated/iconkit/manifest.json"
registry_output = "sample/build/generated/iconkit/kotlin/com/iconkit/sample/IconRegistry.kt"

# ==================== Batch 1: 核心 MVP ====================

[packs.tabler-outline]
enabled = true
batch = 1
source = "assets/upstream/tabler/icons/outline"
output_module = "modules/kit-tabler-outline"
package = "com.iconkit.tabler.outline"
namespace = "Tabler.Outline"
color_mode = "monochrome"             # monochrome | multicolor
style = "outline"                     # outline | filled | duotone | flat
default_stroke_width = 2.0
allow_dynamic_stroke = true
strip_empty_bounds = true             # 剔除 Tabler 透明 24x24 占位框
allow_non_square = false
license = "MIT"
upstream = "https://github.com/tabler/tabler-icons"

[packs.tabler-filled]
enabled = true
batch = 1
source = "assets/upstream/tabler/icons/filled"
output_module = "modules/kit-tabler-filled"
package = "com.iconkit.tabler.filled"
namespace = "Tabler.Filled"
color_mode = "monochrome"
style = "filled"
strip_empty_bounds = true
allow_non_square = false
license = "MIT"
upstream = "https://github.com/tabler/tabler-icons"

[packs.custom]
enabled = false                       # 在本地或内部验收时启用
batch = 1
source = "assets/custom/outline"
filled_source = "assets/custom/filled"
overrides_dir = "assets/custom/overrides"
visibility = "private"                # 本地构建或私有 Maven
output_module = "modules/kit-custom"
package = "com.iconkit.custom"
namespace = "Custom"
color_mode = "monochrome"
default_stroke_width = 2.0
allow_dynamic_stroke = true
strip_empty_bounds = true
allow_non_square = true               # 支持 48x24 等 2:1 组合状态图标
strict_stroke_lint = true             # 强制校验 currentColor、round cap/join
license = "Proprietary"

# ==================== Batch 2: 通用扩展 ====================

[packs.lucide]
enabled = false
batch = 2
source = "assets/upstream/lucide/icons"
output_module = "modules/kit-lucide"
package = "com.iconkit.lucide"
namespace = "Lucide"
color_mode = "monochrome"
style = "outline"
default_stroke_width = 2.0
allow_dynamic_stroke = true
strip_empty_bounds = false
allow_non_square = false
license = "ISC AND MIT"
upstream = "https://github.com/lucide-icons/lucide"

[packs.phosphor-regular]
enabled = false
batch = 2
source = "assets/upstream/phosphor/assets/regular"
output_module = "modules/kit-phosphor-regular"
package = "com.iconkit.phosphor.regular"
namespace = "Phosphor.Regular"
color_mode = "monochrome"
style = "filled"                      # Phosphor 导出的 SVG 为已转曲的填充路径
strip_empty_bounds = true
allow_non_square = false
license = "MIT"
upstream = "https://github.com/phosphor-icons/core"

[packs.phosphor-duotone]
enabled = false
batch = 2
source = "assets/upstream/phosphor/assets/duotone"
output_module = "modules/kit-phosphor-duotone"
package = "com.iconkit.phosphor.duotone"
namespace = "Phosphor.Duotone"
color_mode = "monochrome"
style = "duotone"
allow_path_alpha = true               # 放行 duotone 底层 opacity="0.2"
strip_empty_bounds = true
allow_non_square = false
license = "MIT"
upstream = "https://github.com/phosphor-icons/core"

# ==================== Batch 3: 多色与垂直领域 ====================

[packs.lobe-icons]
enabled = false
batch = 3
source = "assets/upstream/lobe-icons/packages/static-svg/icons"
include_glob = ["*-color.svg", "*.svg"]
exclude_glob = ["*-text*.svg", "*-combine*.svg"]
output_module = "modules/kit-lobe-icons"
package = "com.iconkit.lobe"
namespace = "Lobe"
color_mode = "multicolor"
style = "flat"
allow_gradients = true
allow_non_square = false
license = "MIT"
notice = "AI brand names and logos are trademarks of their respective owners."
upstream = "https://github.com/lobehub/lobe-icons"

[packs.devicon]
enabled = false
batch = 3
source = "assets/upstream/devicon/icons"
include_glob = ["**/*-original.svg", "**/*-plain.svg"]
exclude_glob = ["**/*-wordmark.svg"]
output_module = "modules/kit-devicon"
package = "com.iconkit.devicon"
namespace = "Devicon"
color_mode = "multicolor"
style = "flat"
allow_gradients = true
allow_non_square = false
license = "MIT"
notice = "All product names, logos, and brands are property of their respective owners."
upstream = "https://github.com/devicons/devicon"

[packs.thesvg]
enabled = false
batch = 3
source = "assets/upstream/thesvg/public/icons"
output_module = "modules/kit-thesvg"
package = "com.iconkit.thesvg"
namespace = "TheSvg"
color_mode = "multicolor"
style = "flat"
allow_gradients = true
allow_non_square = true
license = "per-asset"
notice = "Brand names and logos are trademarks of their respective owners."
upstream = "https://github.com/glincker/thesvg"

[packs.flag-icons-4x3]
enabled = false
batch = 3
source = "assets/upstream/flag-icons/flags/4x3"
output_module = "modules/kit-flag-icons-4x3"
package = "com.iconkit.flags.rect"
namespace = "Flags.Rect"
color_mode = "multicolor"
style = "flat"
default_height_dp = 24.0              # 按 4:3 归一化为 32.dp x 24.dp
allow_gradients = true
allow_non_square = true
allow_clip_path = true
license = "MIT"
upstream = "https://github.com/lipis/flag-icons"

[packs.flag-icons-1x1]
enabled = false
batch = 3
source = "assets/upstream/flag-icons/flags/1x1"
output_module = "modules/kit-flag-icons-1x1"
package = "com.iconkit.flags.square"
namespace = "Flags.Square"
color_mode = "multicolor"
style = "flat"
default_height_dp = 24.0              # 归一化为 24.dp x 24.dp
allow_gradients = true
allow_non_square = false
allow_clip_path = true
license = "MIT"
upstream = "https://github.com/lipis/flag-icons"
```

## 6. 构建期转换管线 (`icon-gen` Rust CLI)

### 6.1 单文件转换流程

```mermaid
flowchart LR
    A["原始 SVG"] --> B{"原始 XML<br/>预检"}
    B -- "命中" --> E1["报错中断<br/>报告源文件和不支持特性"]
    B -- "通过" --> C["usvg::Tree::from_str"]
    C --> D{"AST Fail-Fast<br/>校验"}
    D -- "不支持的实际样式<br/>或重名冲突" --> E2["报错中断"]
    D -- "通过" --> F["烘焙 abs_transform<br/>保留路径绘制边界"]
    F --> G["精度截断 (3位)<br/>H/V 简写"]
    G --> H{"超出方法预算?"}
    H -- "是" --> I["拆分路径指令或路径列表<br/>验证 JVM 方法大小"]
    H -- "否" --> J["输出单方法 .kt"]
    I --> K["写入 .kt / Registry / manifest.json"]
    J --> K
```

### 6.2 Fail-Fast 校验规则

在 `usvg` 解析前检查必须拒绝的元素与属性，包括动画、未转曲的 `text` 和不支持的图像、滤镜、遮罩。解析后再检查实际生效的样式、画布和节点，识别 CSS 展开或样式继承后的不支持特性。

生成器直接读取上游与自绘 SVG。保留 `class` 供 `usvg` 解析受支持的内嵌 CSS，Kotlin 只记录解析后的绘制属性。对依赖外部样式表或当前管线无法正确解释的样式，报告源文件和原因。构建过程只读取源 SVG，像素回归用对应的原始资产生成参考 PNG。

`strip-svg-class.ps1` 用于手动清理源文件，普通构建可直接读取含 `class` 的 SVG。如果后续仍需把清理整合到 Rust CLI，可提供显式的清理子命令。届时应验证只修改实际的 `class` 属性，保留其他文本、编码与换行，并对内嵌或外部样式表提示跳过。

| **校验项**       | **检测条件**                                                 | **处理级别**    | **说明**                                                     |
| ---------------- | ------------------------------------------------------------ | --------------- | ------------------------------------------------------------ |
| **动画标签**     | 原始 XML 含 SMIL 或 `@keyframes`                             | Error（中断）   | 提示移入动态图标模块                                         |
| **不支持特性**   | `filter`、`mask`、`Node::Image`、`stroke-dasharray`          | Error（中断）   | `ImageVector` 无对应原生能力                                 |
| **未转曲文字**   | 含 `text` 节点                                               | Error（中断）   | `usvg` 不加载系统字体时会丢字；Lobe / Devicon 需排除 wordmark/text 变体 |
| **组透明度**     | `group.opacity()` 小于 `1.0` 且含多条交叉路径                | Warning / Error | 拆到单路径会导致交叉处颜色加深；`phosphor-duotone` 由 `allow_path_alpha` 放行 |
| **非零原点**     | `viewBox` 原点非 `(0, 0)`                                    | Error（中断）   | 需在源 SVG 中归零偏移                                        |
| **非正方形画布** | `width != height` 且 `allow_non_square = false`              | Error（中断）   | 防止误导入变形图标                                           |
| **自绘 outline** | `strict_stroke_lint = true` 且可见描边未使用 `currentColor`、配置线宽或 `round` cap/join | Error（中断） | 允许样式继承，保持默认描边与 Tabler 一致 |
| **自绘 filled**  | 可见填充未使用 `currentColor`，或清理后没有可见填充 | Error（中断） | 允许继承 `fill="currentColor"`。可见填充无需声明线宽、线帽或连接样式 |
| **边界裁切风险** | 描边路径中心坐标距画布边缘小于 `strokeWidth / 2`             | Warning         | Compose 严格按 `viewport` 裁切，贴边会被切半                 |
| **重名冲突**     | 同一 pack、同一样式生成相同 Kotlin 属性名，或自绘图标与上游同名同样式且缺少覆盖映射 | Error（中断） | `outline/caps-lock.svg` 与 `filled/caps-lock.svg` 各自生成属性 |

### 6.3 `usvg::Tree` 到 `ImageVector` 映射规则

Custom 覆盖在 `assets/custom/overrides/overrides.toml` 中登记。每条映射包含完整的目标 ID 和自绘源路径。使用方可为两种引用分别导入别名，在业务层选择使用哪一枚。生成器仅向私有 Custom 输出写入覆盖项。

```toml
[[overrides]]
target_pack = "tabler-outline"
target_icon_id = "tabler-outline/outline/Send"
source = "assets/custom/outline/send.svg"
style = "outline"
```

- **上游画布。** 用 `tree.size()` 取得解析后的 SVG 画布尺寸，将该画布及其绘制坐标映射到 `viewportWidth/Height`。根 `viewBox` 的变换应用一次，保留 SVG 的缩放和留白语义。Compose 默认 dp 尺寸使用画布的数值与宽高比。配置 `default_height_dp` 时只改默认 dp 尺寸，宽度按比例计算。例如 `640×480` 画布指定默认高度 `24.dp`，viewport 为 `640f × 480f`，默认尺寸为 `32.dp × 24.dp`。
- **Custom 画布。** 要求有效且原点为 `(0, 0)` 的 `viewBox`。其宽高决定默认 dp 尺寸和 viewport。解析画布与 `viewBox` 成同一比例时，将已解析的绘制坐标等比归一到该 viewport，同时换算描边、渐变及裁切坐标。比如 SVG 的 `width="96" height="48" viewBox="0 0 48 24"` 生成 `48.dp × 24.dp`，viewport 为 `48f × 24f`。画布比例冲突时报错并指出源文件和两组尺寸。像素验收将原 SVG 和生成图标渲染到同一比例、同一分辨率的画布。
- **路径指令映射：**
  - `MoveTo` → `moveTo(x, y)`
  - `LineTo` → `lineTo(x, y)`（水平/垂直优化为 `horizontalLineTo` / `verticalLineTo`）
  - `QuadTo` → `quadTo(x1, y1, x2, y2)`
  - `CubicTo` → `curveTo(x1, y1, x2, y2, x3, y3)`
  - `Close` → `close()`
- **渐变映射（Batch 3 启用）：**
  - `LinearGradient` → `Brush.linearGradient(colorStops = ..., start = Offset(...), end = Offset(...))`（应用渐变自身 `transform` 与节点 `abs_transform`）。
  - `RadialGradient` → `Brush.radialGradient(colorStops = ..., center = Offset(...), radius = ...)`。
- **裁切路径（`flag-icons` 启用）：** 将 `group.clip_path()` 映射为 `ImageVector.Builder.group(clipPathData = ...) { ... }`。
- **填充规则：** 显式区分 `PathFillType.NonZero` 与 `PathFillType.EvenOdd`，防止镂空区域被填实。
- **零长度圆点：** 保留 Tabler 习惯的 `0.01` 微偏移（如 `v.01`），避免 Android Skia 丢弃纯零长度路径。

### 6.4 代码体积与字节码优化

1. **公共 DSL 辅助函数（`kit-core`）：** 将重复的 `ImageVector.Builder` 与 `path` 样板封装为 `inline fun`，单文件代码量减少 40%–60%。
2. **合并同样式路径**。保留源路径的绘制边界，验证合并后的填充、描边和透明度等价后再启用。相同样式的重叠路径仍可能改变绘制结果。
3. **浮点精度截断：** `f32` 格式化为最多 3 位小数，去除 `.0` 尾随零。
4. **`H/V` 简写指令：** 减少一半浮点参数。
5. **超大图标自动拆分**。在 `PathBuilder` 层分段追加超长路径，在 `ImageVector.Builder` 层分批追加大量独立短路径。默认以 400 条路径指令作为拆分起点，并以编译后各方法的 `Code` 大小验证。维持绘制顺序、路径边界和 group 裁切范围。

### 6.5 增量生成与缓存

- **Gradle 任务级增量**。声明生成器工件、有效配置、锁文件和选定源目录为输入，声明生成目录为输出。输入及已有输出均有效时，Gradle 可跳过整项生成任务。
- **Rust 图标级增量**。任务执行时重新发现受影响 pack 的源文件，逐图标依据 SVG 内容、影响转换的有效配置和生成器身份（含缓存格式版本）判断命中。增量粒度以源文件为准，文件时间戳仅可辅助判断。命中时复用转换结果，新增或变化的图标才进入转换管线。许可证或来源元数据变化时更新对应产物。只改变上游 tag 且有效转换输入相同时，可复用图形转换结果。
- **删除、重命名与局部生成**。跟踪每个 pack 对生成文件与索引记录的归属。图标删除或改名时清理旧 Kotlin、manifest 和 Registry 记录。`--pack` 处理选定 pack，合并索引时保留其他启用 pack 的记录。禁用 pack 时清理该 pack 的生成产物。
- **缓存恢复与发布**。缓存位于构建目录，缺失、无效或版本变化时重新转换受影响项。重新校验引用与重名约束后暂存并发布产物。失败时保留上一份有效输出。用相同输入验证冷构建与增量构建生成内容一致，公开与内部构建各自使用独立的产物与缓存范围。

生成报告记录本次扫描、转换、缓存命中与删除数量。首版验收以实际转换次数为准，修改一枚 Custom SVG 时只转换这一枚，并更新相关索引。

## 7. Kotlin 运行时 API

### 7.1 核心模块 (`kit-core`)

`kit-core` 使用 Compose Runtime、UI 和 Foundation。`ColorIcon` 使用矢量 painter，保留多色、原始宽高比和内容描述。业务端可按自己的主题组件选择常用的 `Icon()`。

```kotlin
package com.iconkit.core

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter

object KitIcons

/** 多色图标（Lobe / Devicon / theSVG / flag-icons）专用封装，防止被默认 SrcIn tint 染成纯色 */
@Composable
fun ColorIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier
) {
    Image(
        painter = rememberVectorPainter(imageVector),
        contentDescription = contentDescription,
        modifier = modifier
    )
}
```

### 7.2 命名空间与调用示例

公共库层按库严格隔离，防止跨库同名冲突与无意混用不同设计语言：

```Kotlin
// 单色图标：使用标准 Icon()，支持 tint 染色
Icon(KitIcons.Tabler.Outline.Send, contentDescription = null)
Icon(KitIcons.Lucide.Terminal, contentDescription = null)
Icon(KitIcons.Phosphor.Duotone.Folder, contentDescription = null)

// 自绘的两个样式共用文件名，通过样式命名空间选择
Icon(KitIcons.Custom.Outline.CapsLock, contentDescription = null)
Icon(KitIcons.Custom.Filled.CapsLock, contentDescription = null)

// 非正方形自绘图标（48x24）：显式保留 2:1 画布
Icon(
    imageVector = KitIcons.Custom.Outline.ImeZhLowerHalf,
    contentDescription = null,
    modifier = Modifier.size(width = 48.dp, height = 24.dp)
)

// 多色图标：使用 ColorIcon() 或显式传 tint = Color.Unspecified
ColorIcon(KitIcons.Lobe.GeminiColor, contentDescription = null)
ColorIcon(KitIcons.Devicon.KotlinOriginal, contentDescription = null)
ColorIcon(KitIcons.TheSvg.Aws, contentDescription = null)

// 4:3 矩形国旗（默认 32.dp x 24.dp）：仅固定高度以防压扁
ColorIcon(
    imageVector = KitIcons.Flags.Rect.Cn,
    contentDescription = "China",
    modifier = Modifier.height(18.dp)
)
```

### 7.3 动态图标扩展位

遵循 **「静态零负担、动态按需引」** 原则，动画能力不进入 `kit-core`：

- **`kit-animated`（主力）：** 基于静态 `KitIcons` 的纯 Compose 微交互封装（`graphicsLayer`、`animateFloatAsState`、`PathMeasure`），零第三方依赖。
- **`kit-animated-avd` / `kit-lottie`（按需）：** 分别承载路径变形（Morphing）XML 与复杂多图层 Lottie 动效。

### 7.4 私有自绘与覆盖

普通自绘图标以 pack、样式和规范化名称区分。manifest 和预览 Registry 保留样式维度，分别索引两个同名变体。`24x24/` 等子目录仅用于资产组织，同一样式跨目录生成相同 Kotlin 属性时报告两条源路径。

覆盖映射记录目标 pack、目标 iconId、自绘源路径和自绘样式。目标引用应唯一定位到具体样式。转换器验证目标存在与映射唯一，然后在 `kit-custom` 对应的 `KitIcons.Custom.Outline` 或 `KitIcons.Custom.Filled` 下生成专用属性。业务项目用自己的别名层显式选择原版或自绘版。上游图标继续由各自的公开 pack 提供。

内部 Android 示例可按映射对照原版与自绘版。Maven Central 的产物使用公开资产清单，发布前验证每项资产来源。

## 8. 网页选图与 Android 验收

### 8.1 业务项目的网页选图

业务项目在对应 Android App 模块应用可选插件 `io.github.jinghu-moon.iconkit-picker`，再从业务仓库根目录运行 `.\gradlew.bat :app:iconkitPicker`。插件 JAR 随附由 `preview/web-host` 构建的静态页面。任务在 `127.0.0.1` 启动本地服务并打开浏览器，同时打印地址。关闭任务即可停止服务。使用方只需已有的 Gradle、JDK 和浏览器。

- **图标包范围。** 任务读取 App 模块 `releaseRuntimeClasspath` 的已解析 Maven 组件，以最终解析的 group、artifact、version 识别图标包，包含传递进入该配置的 pack。带 flavor 的项目通过 `-PiconkitPickerConfiguration=demoReleaseRuntimeClasspath` 指定实际存在的配置。仅在选图任务中读取依赖解析结果。按 IconKit Maven group 和 `iconkit-<pack>` 识别图标包，跳过 `iconkit-core` 与动画模块。当前以 Maven 依赖为入口，本地包可先发布到本地 Maven。
- **版本化目录。** 从与 AAR 同一次生成的清单，在 `build/generated/iconkit/` 下导出 `catalog/v1/<group>/<artifact>/<version>/index.json` 和独立 PNG 缩略图。目录头记录 schema 和 Maven 坐标，条目记录稳定 `iconId`、名称、样式、Kotlin 引用、所需 import 和相对缩略图路径。目录包含该包发布的每枚图标，索引集合与生成的公开 API 一致。缩略图由 `resvg` 从对应 SVG 生成并保留宽高比。目录版本缺失或不匹配时显示该包的具体坐标及原因。
- **加载与复制。** 页面经本地服务获取已解析 pack 对应版本的完整轻量索引，搜索可覆盖尚未在业务代码中使用的图标。缩略图按可见范围请求，切换筛选或翻页时继续按需加载。支持按名称、pack 和样式筛选，复制 Kotlin 引用及所需的 import，多选时合并重复 import，简单名称冲突时生成 Kotlin 导入别名和对应的属性引用。页面数据按包版本隔离。
- **界面。** 导航和操作使用 Tabler 图标。当已解析的目录中包含 Tabler Outline 时，网页默认显示该包，切换到全部图标包可搜索整个已引入范围。界面提供英文和简体中文，保存语言偏好。图标名称与 Kotlin 引用沿用目录中的标识。
- **网页渲染对比。** 在选中图标后点击 Compare，可查看同一回归报告里的源 SVG（resvg）和 Android Compose 截图。提供并排视图、可调 Compose 不透明度的洋葱叠图，以及按最大 RGB 通道差着色的热力图。报告展示实际尺寸、采样参数、差异像素数和判定。热力图把 1–12 级差异与达到 13 级的回归计数区分开，判定直接来自报告。通过 `-PiconkitPickerPixelReportsDir=<path>` 或私有 `-PiconkitPickerPrivatePixelReportsDir=<path>` 指向对应完整或定向像素回归的 `shards-N/evidence` 目录，服务按已解析包的目录条目、图标 ID、源哈希和上游版本匹配证据。页面在打开对比时加载报告和两张 PNG，缺少匹配报告时显示原因。
- **交付。** 公开目录随精确的 AAR 版本发布到仓库的 `catalog` 分支，由 `https://raw.githubusercontent.com/jinghu-moon/iconkit/catalog/` 提供 HTTPS 访问。用 `-PiconkitPickerCatalogDir=<path>` 指定包含 `catalog/` 的目录，可供本地发布和私有 Custom 使用。按坐标优先读取本地目录，公开包缺本地条目时从远程目录获取，私有 Custom 只查本地。公开目录只导出有权再分发的图标及适用声明。插件、Vue 页面和目录资产均在开发工具侧交付。发布验收检查它们与 Android 运行时依赖及 APK/AAB 的隔离。

### 8.2 内部 Android 调试示例

内部 `sample` 使用 Jetpack Compose 渲染实际生成的 `ImageVector`。选图、调参和调试索引随示例 APK 构建。业务依赖由各图标 pack 和 `kit-core` 的 AAR 提供。

- **选图与复制**。按名称、pack、样式、来源和差异状态检索，加载启用的图标包。详情展示 Kotlin 引用与必要的 import，可复制到业务工程。
- **渲染调参**。在 Android 上检查默认尺寸、原始宽高比、明暗背景、单色 tint 和受支持的动态描边。用 Tabler 与 Custom 混排检查对齐和线宽，Lucide 接入后可加入对照。
- **核对差异**。像素回归以 `resvg` 从源 SVG 生成的 PNG 为参考，与 Android Compose 截图比较。报告保存参考图、截图、差值图、渲染参数与 `diffRatio`。示例可从匹配的报告读取证据。实时调参和固定参数的回归结果各自标明参数。
- **范围隔离**。示例按 pack 生成调试索引，内部配置可选用私有 Custom。发布验收检查 AAR 和 POM 只引用生产依赖。

## 9. 质量保障与升级回归测试

### 9.1 上游同步与 CI 回归流程

从仓库根目录执行 `pwsh -File scripts/sync-upstream.ps1 -lib tabler -Sparse` 重放锁定版本，加 `-Update` 检查上游正式版本。候选升级从独立检出里的脚本路径执行，脚本写入候选目录的锁文件。

以 Tabler 为首个同步来源，同一上游版本的 `outline` 和 `filled` 一起验收。升级时读取当前 `icons.lock` 作为比较基线，同步候选版本的图标与许可证，并输出增、改、删清单。候选版本通过验收后，提交更新后的锁文件与生成结果。`icons.lock` 记录已验收的上游版本、提交和资产校验和，以便后续构建复现。

```mermaid
flowchart LR
    S1["1. 读取当前同步基线<br/>首次同步建立基线"] --> S2["2. 同步上游正式版本<br/>生成受影响的图标包"]
    S2 --> S3{"3. 重名冲突 &<br/>AST 校验"}
    S3 -- "失败" --> F1["人工处理:<br/>删自绘 / 移入 overrides / 排除"]
    S3 -- "通过" --> S4["4. 对比图标与许可证变更<br/>输出增/改/删清单"]
    S4 --> S5["5. CI 像素回归<br/>resvg PNG vs Android Compose PNG (8x)"]
    S5 --> S6{"diffRatio > 0.5%?"}
    S6 -- "是" --> F2["标记 fail 回填 manifest<br/>下载差值报告复核"]
    S6 -- "否" --> S7["6. 更新 icons.lock<br/>通过其余验收后发布"]
```

像素比较从 Phase 1 起使用 `8×` 渲染，`24×24` 对应 `192×192`。双方使用同一尺寸、背景和色彩空间，以 8 位预乘 RGBA 比较。任一通道绝对差大于 12 的像素计入差异，`diffRatio` 为差异像素数除以实际画布总像素数。零差异标记 `pass`，大于零且不超过 `0.5%` 标记 `warn`，超过 `0.5%` 标记 `fail`。截图工具优先验证 Paparazzi 与目标 AGP 的兼容性。

Phase 4 的品牌和旗帜回归使用同一套三倍超采样。resvg 与 Android Compose 各自输出 `24×` 的原始截图，两张图使用相同的 `3×3` 像素平均规则还原到 `8×` 画布后比较。保留原始截图和采样倍数。尺寸、单通道门限和差异比例的分母均按 `8×` 画布计算。

Phase 5 的全量回归以 24 dp 高度统一取样，保持图标宽高比。Paparazzi 保留原始分辨率，采样倍数最高为 8，受 4096 像素的画布长边限制。两侧以同一倍数渲染并平均还原到 `8×` 画布。报告记录实际采样倍数，本地与 CI 使用相同的默认配置。

## 10. 分发、版本管理与合规

### 10.1 跨项目分发

整个项目对外使用 **IconKit · Icon packs for Jetpack Compose**。仓库名使用 `jinghu-moon/iconkit`，Maven group 计划使用 `io.github.jinghu-moon`，发布前在 Maven Central 验证命名空间。artifact 采用 `iconkit-<pack>`，例如 `iconkit-tabler-outline`、`iconkit-tabler-filled`、`iconkit-lucide`、`iconkit-phosphor-duotone` 和 `iconkit-flag-icons-4x3`。

Kotlin 公共包名固定为 `com.iconkit.*`，Gradle 模块目录采用 `modules/kit-<pack>`。三者各自用于源码导入、工程组织和 Maven 依赖解析。首次公开发布前将 Kotlin 的包名、导入和属性写入 API 快照。

首版坐标示例为 `io.github.jinghu-moon:iconkit-tabler-outline:0.1.0`。IconKit 使用独立的发布版本，Git tag 示例为 `v0.1.0`。每次发布在 Release Notes 中注明各图标包对应的上游版本、已验证的消费工具链及 SDK 要求。

| **阶段**         | **分发方式**                         | **特点**                            |
| ---------------- | ------------------------------------ | ----------------------------------- |
| **本地高频迭代** | Gradle `includeBuild("../IconKit")`  | 修改自绘 SVG 后可重新生成验证       |
| **内部复用**     | 私有 Maven                           | `kit-custom` 与已授权的内部分发资产 |
| **首版消费验收** | `mavenLocal()`                       | 仓库外 Android 项目按 Maven 坐标消费 AAR |
| **公开发布**     | Maven Central                        | 通过验证的命名空间按 pack 发布      |
| **网页选图**     | Maven Central 插件与版本化静态目录   | 插件和 marker 单独交付，目录与图标包版本关联 |

业务消费预编译 AAR 时只需 Android 工具链。通过 `includeBuild` 从源码生成图标时使用 IconKit 的构建工具链，包括 Rust。

#### 业务 App 接入示例

公开发布后，业务工程的依赖仓库及 `pluginManagement.repositories` 应包含 `mavenCentral()`，后者用于解析可选的选图插件。在已配置 Android 应用插件的 `app/build.gradle.kts` 中合并以下配置，版本号为首版示例。

```kotlin
plugins {
    id("io.github.jinghu-moon.iconkit-picker") version "0.1.0"
}

dependencies {
    implementation("io.github.jinghu-moon:iconkit-tabler-outline:0.1.0")
}

android {
    buildTypes {
        release {
            isMinifyEnabled = true
        }
    }
}
```

只使用图标的 App 添加所需 pack 依赖即可，pack 的依赖元数据向消费项目提供 `kit-core`。按选图页复制的准确 import 引用 `KitIcons.Tabler.Outline.Send` 等属性。Gradle 解析的是完整 pack AAR。App 的 release 启用 R8 后，以最终代码可达性裁剪图标，宽泛的 keep 规则或全量运行时引用会保留相应代码。网页选过哪些图标与 R8 的判断无关。

### 10.2 开源协议与商标合规

- **IconKit 自有代码**采用根目录 [MIT 许可证](../LICENSE)。当前 `kit-custom` 的自绘资产按私有授权管理，限本地和私有 Maven 分发。基于上游图标修改的资产保留相应上游声明。
- **按实际同步版本保留声明**。在 `LICENSES/<pack>/` 保存上游 tag 或 commit 对应的许可证原文和版权声明，在 `THIRD_PARTY_NOTICES.md` 汇总来源和相关声明。每个发布的 AAR 和源码包都附带适用声明，POM 记录适用许可证。
- **Lucide** 保留完整上游许可证文件，其中包含 ISC 正文、Feather 来源图标清单和 MIT 版权声明。[上游 LICENSE](https://github.com/lucide-icons/lucide/blob/main/LICENSE)
- **Lobe Icons、Devicon 与 theSVG 品牌资产**。收录前核对品牌指南和再分发权限，发布时附上来源与适用品牌声明，避免暗示品牌背书。[Lobe Icons LICENSE](https://github.com/lobehub/lobe-icons/blob/master/LICENSE) · [Devicon 品牌声明](https://github.com/devicons/devicon#readme) · [theSVG 商标政策](https://github.com/glincker/thesvg/blob/main/TRADEMARK.md)
- **theSVG** 按图标记录源路径、版本、许可证和所需声明。初期仅收录已确认允许再分发的资产。`Fair Use`、`Proprietary` 及权利未确认的素材暂不收录。自 2026-12-02 起适用专门许可的 UI 图标暂不接入。该许可对再分发的包元数据、README、许可证及展示页面署名有专门条件。[仓库 LICENSE](https://github.com/glincker/thesvg/blob/main/LICENSE) · [逐图标许可说明](https://github.com/glincker/thesvg/blob/main/LEGAL.md) · [UI 图标许可](https://github.com/glincker/thesvg/blob/main/licenses/thesvg-ui-icons-license.md)
- **flag-icons** 的 `4:3` 和 `1:1` 包分别附带 MIT 原文。国旗和国徽的使用同时遵循适用的当地规则。[上游 LICENSE](https://github.com/lipis/flag-icons/blob/main/LICENSE)

## 11. 分阶段实施路线图

```mermaid
flowchart LR
    P0["Phase 0: 工程与测试基线<br/>Android 工具链、导入、截图验证"]
    P1["Phase 1: 上游同步与 Android 消费<br/>Batch 1<br/>kit-core + icon-gen<br/>Tabler + Custom"]
    P2["Phase 2: 网页选图与 Android 验收<br/>Batch 1<br/>外部选图命令、渲染及差异证据"]
    P3["Phase 3: 通用库扩展<br/>Batch 2<br/>lucide-icons<br/>Phosphor (按字重拆包)"]
    P4["Phase 4: 多色与垂直<br/>Batch 3<br/>Lobe / Devicon / theSVG<br/>flag-icons (4:3 & 1:1)"]
    P5["Phase 5: 扩大 CI 覆盖与动态扩展<br/>持续演进<br/>全量像素回归<br/>kit-animated"]

    P0 --> P1 --> P2 --> P3 --> P4 --> P5
```

| **阶段**                       | **对应批次** | **核心交付物**                                               | **验收标准**                                                 |
| ------------------------------ | ------------ | ------------------------------------------------------------ | ------------------------------------------------------------ |
| **Phase 0：工程与测试基线** | 准备 | 固定 Android 工具链、最小编译与截图工程 | 验证 pack 独立导入、运行时依赖边界、外部 AAR 消费、release R8 和 Compose 截图，再固定首版工具链组合。 |
| **Phase 1：上游同步与 Android 消费** | **Batch 1** | `kit-core`、`icon-gen`、`icons.toml`、`icons.lock`、Tabler 两个 pack、内部 `custom` | Tabler 两个 pack 完成上游同步与 Android 样本像素回归。仓库外 Compose App 按 Maven 坐标引入并验证 R8。`24×24` 与 `48×24` 自绘 SVG 在内部构建通过转换与校验。 |
| **Phase 2：网页选图与 Android 验收** | **Batch 1** | 选图插件、版本化目录、内部 `sample` 和回归报告 | 仓库外 App 能启动网页、搜索已引入 pack 的全部图标并复制可编译引用。Android 示例展示真实渲染与差值证据。 |
| **Phase 3：通用库扩展**        | **Batch 2**  | `lucide-icons`、`Phosphor Icons`（按需字重子模块）           | 仅改配置即可接入新库；`phosphor-duotone` 的 `fillAlpha` 渲染准确 |
| **Phase 4：多色与垂直领域**    | **Batch 3**  | `Lobe Icons`、`devicons/devicon`、`theSVG`、`flag-icons`（`4:3` & `1:1`） | 线性/径向渐变 `Brush` 映射准确；`clipPath` 正常；复杂国旗自动拆分无 JVM 64KB 报错；含滤镜/文字图标被明确拦截或过滤 |
| **Phase 5：扩大 CI 覆盖与动态扩展** | 持续演进 | 全量 Android 像素回归、Maven Central、公开选图目录、`kit-animated` | 上游同步产出变更清单与 `diffRatio`，公网目录和插件匹配公开 AAR 版本，私有资产保持隔离。 |

Phase 1 先用 `resvg` 和 Android Compose 对代表性样例做像素回归，覆盖 0.01 微偏移圆点、圆角描边、镂空和填充。再验收 Maven 本地发布、仓库外消费和 R8 裁剪。各阶段的测试依赖与过关条件见 [TDD 实施任务](02-iconkit-tdd-implementation-tasks.md)。
