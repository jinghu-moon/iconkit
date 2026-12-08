# IconKit TDD 实施任务

本文将 [IconKit 架构设计 v1.9](01-iconkit-architecture-design.md) 拆为可独立测试和验收的任务。IconKit 只面向 Android Jetpack Compose，首版覆盖 Tabler 与自绘资产，随后接入其他图标源并扩大回归覆盖。Rust `usvg` 在构建期解析源 SVG 并生成 Kotlin `ImageVector`，各图标包交付 Android AAR。

## 1. 项目基线与参考

| 范围 | 当前状态 | 对实施任务的影响 |
| --- | --- | --- |
| 仓库及授权 | `jinghu-moon/iconkit`，自有代码为 MIT，`kit-custom` 用于内部资产 | 公开 Maven 坐标采用 `io.github.jinghu-moon:iconkit-<pack>`，发布前验证命名空间。Kotlin 公共包名采用 `com.iconkit.*` |
| 上游资产 | [同步脚本](../scripts/sync-upstream.ps1)和 [icons.lock](../icons.lock) 已存在，本地 `assets/upstream/` 有七个上游检出，`assets/custom/` 为内部资产挂载点 | 首版验证 Tabler 和内部 Custom。锁文件的七条记录表明已有同步资产，各 pack 按阶段完成转换和验收 |
| Kotlin 与 Rust | Phase 0 已建立 Android 库、独立消费 fixture、Paparazzi 截图与 Rust CLI | 首版开发基线为 Kotlin 和 Compose 编译器插件 `2.5.0`。验证过的 SDK 与构建入口见 [README](../README.md) |

以下回归目标来自对旧项目 `compose-icons` 的检查。IconKit 用自有 fixture 重现这些问题。

| 参考 | IconKit 的验收重点 |
| --- | --- |
| 旧 Rust CLI 在部分资产读取或解析失败时用 `.ok()?` 跳过 | 对坏 SVG 断言非零退出、可定位诊断和输出保留。生成快照需用 Kotlin 编译及渲染验证 |
| 旧转换器把组透明度乘到子路径，并尝试将 mask 降级为 clip | 验证重叠与组合语义。遇到无法等价表达的特性时，拒绝或显式排除 |
| 旧预览的两侧共用同一份转换后路径 | 用原 SVG 生成参考图，与真实 Android Compose 截图比较。已知差异样例必须能被检出 |
| 旧项目有公开 API 快照和 R8 样例，截图测试因 AGP 兼容问题从 Paparazzi 迁到 Roborazzi | 验证 API、DEX 和渲染产物，在选定 AGP 上先实测 Paparazzi |

## 2. TDD 执行方式

每个未勾选的任务按 **RED → GREEN → REFACTOR** 完成，任务标题中的 ID 用于标记依赖、测试报告及缺陷。

1. **RED** 写最小可失败测试，明确输入、预期和失败原因。运行指定测试并记录断言或编译失败。工具链故障单独处理。修复已有缺陷时先复现，给后续重构留一条验证原行为的测试。
2. **GREEN** 实现当前测试所需的最小行为，跑关联正反例和上游调用链。端到端任务使用真实 Gradle、Rust CLI、Android 渲染或发布包。
3. **REFACTOR** 在测试通过后整理重复逻辑和契约，再跑任务目标与相邻阶段测试。如需更新快照，审阅代码、公开 API 或渲染变化，并记录更新原因。
4. **完成** 将测试入口、fixture 和相关实现提交在可复现的一组变更中。记录环境、命令、测试结果、产物位置和仍需处理的失败。阶段验收以阶段出口为准。

| 层级 | 测试位置及工具 | 主要断言 |
| --- | --- | --- |
| 上游同步 | `scripts/tests/`，PowerShell 7，Pester 或独立进程，临时 Git fixture | Release/tag 选择、SHA、锁文件和失败重试 |
| Rust | `tools/icon-gen/tests/`，`cargo test --locked` | 配置、SVG 语义、命名、CLI 退出码、确定性生成与 Kotlin 快照 |
| Kotlin/Gradle | 各模块单测、Gradle TestKit 或最小消费工程 | Android 编译、公开 API、依赖图、增量生成和 AAR 发布物 |
| 渲染 | `regression/pixel-diff/`，resvg 与 Android Compose 截图 | 图形语义、宽高比、主题染色、像素与基线证据 |
| Android 示例 | `sample/`，Compose UI 测试与设备或模拟器 smoke test | 选图、索引、真实矢量绘制和回归报告关联 |
| 业务网页选图 | 仓库外 Android fixture、Gradle 插件测试与浏览器测试 | 按解析版本选包、全量搜索、缩略图按需请求、复制代码可编译及发布隔离 |
| 发布 | 仓库外 Android fixture、Gradle 发布检查、R8 与产物检查 | Maven 坐标、Android 依赖解析、许可证、按需裁剪及 APK 渲染 |

**测试数据。** 单测用最小手写 SVG 和小型临时 Git 仓库。锁定版本的真实上游资产用于阶段集成测试，并记录相对路径与来源。普通 PR 的基础测试不拉取实时最新版本。所有图标 pack 的样例均按相应授权保存和分发。

```mermaid
flowchart LR
    A["Phase 0 工程与测试基线"] --> B["Phase 1 Tabler、Custom 与 Android"]
    B --> C["Phase 2 网页选图与 Android 验收"]
    C --> D["Phase 3 Lucide 与 Phosphor"]
    D --> E["Phase 4 多色、品牌与旗帜"]
    E --> F["Phase 5 全量回归、发布与动画"]
```

## 3. Phase 0 · 工程与测试基线

### [x] P0-01 建立工具链与消费工程入口

- **RED** 建立最小 Android 库、仓库外消费 App 和 Rust CLI smoke test。令消费 App 通过 Maven 坐标依赖最小 AAR，验证 AAR 尚未发布时依赖解析失败。为 release 构建记录 R8 执行和 APK 产物，检查候选 Compose 依赖的 AAR 元数据与 SDK 下限。
- **GREEN** 以 Kotlin `2.5.0` 和同版本 Compose 编译器插件建立工程，选用相互兼容的稳定 JDK、Gradle、AGP 与 Jetpack Compose 库。用 `com.android.library` 构建最小 AAR 并发布到本地 Maven。升级仓库外 `com.android.application` 消费工程到计划支持的工具链，按坐标解析 AAR、构建 APK，并跑通启用 R8 的 release 构建。用 `scripts/sync-upstream.ps1` 同步资产。
- **REFACTOR** 用 Gradle Wrapper 和版本目录记录候选组合，用 `rust-toolchain.toml` 和 `Cargo.lock` 固定 Rust 工具链与依赖。统一 CI 与本地版本来源，以仓库相对路径运行，验证路径含空格和 Windows 换行。

### [x] P0-02 验证发布 API 与截图工具（依赖 P0-01）

- **RED** 用只依赖单个 pack 的消费者分别编译 `KitIcons.Tabler.Outline.Send` 和 `KitIcons.Tabler.Filled.Home`。在只使用 Foundation 的消费者中调用 `ColorIcon`，验证多色、非方形比例、内容描述和依赖图中没有 Material 2/3。用真实 Compose 绘制矢量并运行 Paparazzi smoke test。
- **GREEN** 固定 Kotlin 包名 `com.iconkit.*`、Gradle 模块目录 `modules/kit-<pack>` 和公开 Maven 坐标 `io.github.jinghu-moon:iconkit-<pack>`。各 pack 用扩展属性实现 API，验证导入和补全。`ColorIcon` 使用 Foundation `Image` 和 `rememberVectorPainter`。确认仓库外消费 App 能渲染一枚来自本地 Maven AAR 的图标。用实际 Compose 截图验证 Paparazzi 与所选 AGP 的兼容性，若不兼容则记录原因，经评审采用 Roborazzi 或设备截图。
- **REFACTOR** 固化编译样例和公开 API 形态供回归。将截图工具的接入与像素比较算法解耦。

### [x] P0-03 建立本地与 CI 共用的测试入口（依赖 P0-01）

- **RED** 验证缺失 fixture、空测试集、未运行的编译任务及缺失 AAR 或 PNG 时可定位失败。
- **GREEN** 固定 Rust、Android 编译、截图及发布验收入口与报告目录。最小 CI 验证格式、单测和编译，记录测试数与退出状态。
- **REFACTOR** 让本地与 CI 共用同一入口。生成产物写入构建目录，入库的 fixture、公开 API 快照和审核后的基线可追踪。

**阶段出口。** 空白环境可复现最小构建。两个 Tabler 模块各自可被消费，仓库外 App 的 AAR 解析、图标渲染和 release R8 构建均通过，截图任务产出 PNG。确认并固定 Android 工具链版本，记录已验证的消费组合和 SDK 要求。后续升级复跑这组验收。

**验收记录。** `pwsh -File scripts/check-phase0.ps1 -ProbeMissingArtifact` 通过。两个独立 Maven 消费 App 均产出 release APK、R8 mapping 和 Compose 截图，四项 Android 测试及两项 Rust CLI 测试通过。AAR 缺失、空测试集、缺失 R8 任务和 PNG 的反例均可定位。开发门禁与 CI 共用脚本，证据写入 `build/reports/iconkit/phase0/`。

## 4. Phase 1 · Tabler、Custom 与 Android 消费

### [x] P1-01 验证同步、锁文件与候选版本（依赖 P0-01）

- **RED** 在 PowerShell 7 中用临时 Git 仓库验证 `-lib tabler` 选择正式 Release、按锁重放、`-Ref` 指定 tag 或 commit。缺失或漂移的 tag、损坏校验和和脏检出应明确失败。同步 Tabler 时保留已有其他 pack 记录，候选操作失败时正式锁文件保持可重放。
- **GREEN** 从独立候选检出运行同步，使脚本在候选目录写入 tag、完整 40 位 SHA 和 64 位 `assetSha256`。请求受限、网络失败或 Git 校验失败时报告原因。通过生成和渲染验收后合入候选锁文件。
- **REFACTOR** 固化 schema v1 与校验和定义。现有脚本按选定目录和许可文件的 Git 树条目计算 SHA-256。保留其他库的同步能力，Lobe 规则与并发写入的专项验收分别在 P4-02、P5-02。

### [x] P1-02 配置、资产路径与增删改清单（依赖 P1-01）

- **RED** 新增 `icons.toml` 测试，覆盖未知字段、重复 pack、禁用状态、非法路径、缺少 LICENSE、目录不符、`--pack` 和可重现的枚举顺序。用旧、新 fixture 证明内容变更、删除、许可证变更和只有版本变化四种结果。
- **GREEN** 配置直接指向 `assets/upstream/tabler/icons/{outline,filled}` 及 `assets/custom/{outline,filled,overrides}`。区分上游资产校验和变化与已收录 SVG/API 变化。输出新增、修改、删除、许可变化及跳过原因。
- **REFACTOR** 把 pack 配置作为 Rust 生成、Gradle 任务和预览打包的共同输入。用显式 fixture 测试符号链接、Windows 大小写和目录越界处理。

### [x] P1-03 SVG 原始预检与语义转换（依赖 P1-02）

- **RED** 手写 XML fixture 覆盖损坏 SVG、SMIL、`@keyframes`、未转曲文字、`image`、滤镜、遮罩、虚线、外部资源、空图、CSS 生效的不支持属性。正例覆盖 path、形状、内联 CSS、内部 `use`、嵌套 transform 和圆弧。测试失败诊断包含 pack、源文件和原因。
- **GREEN** 先检查原始 XML，再通过 `usvg` 解析和 AST 校验。保存绘制顺序、可见性、填充规则、alpha、线帽和连接样式。验证非零 viewBox 原点、非等比画布与非法数值。用显式 `width/height` 与 `viewBox` 不同的上游 fixture 验证 viewport 对应解析画布，根变换应用一次。对描边越界产生可定位警告。
- **REFACTOR** 将预检、映射和诊断分开。用重叠子路径证明整体透明度无法直接乘到每条路径。单路径可等价时按规则放行，无法保持合成效果时失败。

**样式处理用例。** RED 用受支持的内嵌类选择器和只有冗余 `class` 的两个 SVG，分别验证生效样式被保留、冗余类名对矢量绘制无影响。外部样式表 fixture 应产生定位诊断。GREEN 直接读取带 `class` 的源文件并按生效样式生成，测试前后源文件字节一致。REFACTOR 复用预检与渲染 fixture。`strip-svg-class.ps1` 继续用于手动清理，单独的 Rust 清理命令按实际需求立项。

### [x] P1-04 Kotlin 生成与文件事务（依赖 P0-02、P1-03）

- **RED** 编写 Kotlin 源码快照和真实编译测试。覆盖 `MoveTo`、`LineTo`、`QuadTo`、`CubicTo`、`Close`、`EvenOdd`、`NonZero`、标识符与文件名冲突、数字开头、保留字及稳定命名。模拟写入失败，断言输出保持上一版或整批可回滚。
- **GREEN** 生成各 pack 的静态 `ImageVector` getter 并编译 Android AAR。保持浮点字面量合法，验证排序、文件名、换行与构建主机路径差异不改变产物内容。使用暂存目录发布受管理的输出，按归属删除失效产物。
- **REFACTOR** 提取共享模板和 Kotlin DSL，将公开 API 快照与实现快照分开验证。每枚图标独立可达。对 `kit-core` 检查允许的 Compose Runtime、UI 和 Foundation 依赖，验证生成包与预览、Rust、SVG 解析及 Material 实现隔离。

### [x] P1-04a Rust 图标级增量生成（依赖 P1-04）

- **RED** 用包含两个 pack 的 fixture 验证首次全量转换、重复运行转换数为零、改单图时只转换一项。覆盖新增、删除、重命名、尺寸子目录迁移、`--pack` 范围、禁用 pack、有效配置或生成器版本变化及坏缓存。断言原始 SVG 字节一致、失败后上一份输出可用、相同输入下全量和增量产物等价。
- **GREEN** 声明 Gradle 任务输入输出，实现第二层图标级缓存。键覆盖源 SVG 内容、有效转换配置和生成器身份（含缓存格式版本）。跟踪 Kotlin 与索引记录归属，更新受影响条目，局部生成保留其他启用 pack 的记录。许可证或上游元数据改动触发相关产物更新，未变的绘制结果可复用。坏缓存回退重算。
- **REFACTOR** 统一完整生成和增量生成的冲突校验与输出发布。公开和内部生成的缓存及输出独立。报告记录扫描、转换、命中和删除数量，测试直接断言转换数。Phase 1 验收 Kotlin 与生成报告，P2-01 将同一套增删用例扩展到 manifest 和 Android 调试索引。

### [x] P1-05 Tabler 两种样式的完整接入（依赖 P1-04a）

- **RED** 用锁定版本测试 `outline` 与 `filled` 全量枚举、同名不同样式、透明占位框移除、`currentColor`、`0.01` 圆点、主题染色。断言收录数等于成功生成数加显式排除数，每个排除项有原因。
- **GREEN** 生成两个按 pack 命名的模块。仅移除不可见且不影响裁切、组合和画布定义的占位几何。保留默认描边及颜色语义。对支持动态描边的样式提供显式按宽度构建的入口，并验证默认宽度与静态实例一致。
- **REFACTOR** 用锁定版本的 Tabler 两个 pack 重跑 P1-04a 的增量断言，验证局部重跑和变体禁用时的输出归属。

### [x] P1-06 自绘图标、重名与显式覆盖（依赖 P1-04a）

- **RED** 两个样式目录各放一枚 `caps-lock.svg`，验证 `KitIcons.Custom.Outline.CapsLock` 和 `KitIcons.Custom.Filled.CapsLock` 可同时编译且具有不同 iconId。在同一样式的两个尺寸目录放同名文件，断言冲突诊断列出两条路径。覆盖 `48×24`、缺失 outline 圆角描边、filled 继承 `fill="currentColor"` 且无需描边属性，以及无可见填充或硬编码填充的反例。为 `viewBox="0 0 48 24"` 加入 `width="96" height="48"` 正例和 `width="48" height="48"` 反例。断言正例生成 `48.dp × 24.dp` 的默认尺寸和 `48f × 24f` 的 viewport，反例报告源路径和两组尺寸。验证未声明的上游同名同样式冲突、重复覆盖与错误的目标样式。
- **GREEN** 从 outline 与 filled 目录递归发现 SVG，用 pack、样式、规范化名称生成 ID，按各自样式校验并生成属性。按 01 §6.3 用 `viewBox` 确定 Custom 的默认尺寸与 viewport，并等比换算解析后的坐标和描边。覆盖映射指定目标 pack、含样式的目标引用、自绘源路径及自绘样式，业务通过别名层选用。保留来源及适用声明，资产和产物用于本地或私有 Maven。公开测试使用可公开的同构 fixture。
- **REFACTOR** 共享命名和生成逻辑，保留两种样式各自的校验。修改一枚 Custom SVG，断言只转换该图标，并验证公开 pack 的 API、生成源码和渲染结果一致。回归验证原版与覆盖版可同时导入。P2-01 验证两个同名变体各有一条记录，P5-03 验证发布隔离。

### [x] P1-07a Android 样本像素回归（依赖 P1-05、P1-06）

- **RED** 测试尺寸不符、全透明、单通道差 12/13、差异比例等于/超过 0.5% 和非方形分母。用 Tabler 圆点、圆角描边、`EvenOdd` 镂空、Custom `48×24` 及同名 outline/filled 样例取样。两种样式各自与源 SVG 对比，并验证染色。加入 P1-06 声明尺寸与 `viewBox` 数值不同的等比正例，在相同分辨率下比较归一后的 Compose 和 SVG。加入已知偏移和颜色错误，证明比较能失败。
- **GREEN** resvg 与 Android Compose 采用相同的背景、色彩空间和画布，按 `8×` 渲染。统一转换为 8 位预乘 RGBA，令完全透明像素的 RGB 为零。任一通道绝对差大于 12 时计该像素。以实际宽 × 高为分母求 `diffRatio`。零差异为 `pass`，大于零且不超过 0.5% 为 `warn`，超过 0.5% 为 `fail`。尺寸错误和渲染失败单独报告。输出基准 PNG、Android 截图、差值 PNG 和结构化结果。
- **REFACTOR** 固定 fixture、密度和截图环境。将比较算法与截图工具解耦。公开用例采用可公开的自绘 fixture，私有素材在内部运行。

### [x] P1-07b Maven 本地消费与 R8 验证（依赖 P1-07a）

- **RED** 建立仓库外消费测试，验证缺失 AAR、错误 POM、扩展导入不可见或缺少许可会失败。建立零引用、少量引用与显式全量保留三组 release 对照，选一枚未引用、在未收缩版本中确实拥有 `*Kt` 类及缓存字段的图标作为哨兵。
- **GREEN** 将 Tabler 包发布到 `mavenLocal()` 或测试临时 Maven 仓库。用外部项目分别只引入一个或同时引入两个包，验证编译和运行。在单独的本地或私有 Maven 验收中验证 Custom。核对 AAR、源码包、POM、许可与运行时依赖。外部 App 仅声明 pack 依赖即可编译引用，包的元数据提供 `kit-core`。记录完整 AAR 与 R8 后 APK/AAB 的图标保留范围。
- **REFACTOR** 对照 mapping、usage 与 DEX，验证未引用哨兵的顶层 `*Kt` 类、getter 和私有 `ImageVector?` 缓存字段均被剥离，考虑 R8 的重命名、内联和合并。验证引用的图标可渲染，记录 APK 体积作为辅助证据。

**阶段出口**：两个 Tabler pack 从同一正式上游版本生成。Custom 样式与覆盖验证通过。外部 Android 业务工程能按 Maven 坐标引入和运行，样本像素回归及 R8 检查通过。

**验证记录。** `pwsh -NoProfile -File scripts/check-phase1.ps1 -IncludePrivate` 通过。Tabler v3.55.0 共生成 6,898 枚图标，outline 5,525 枚、filled 1,373 枚。私有 Custom 生成 16 枚图标。四组 Tabler、三组 Custom 与一组 2:1 镂空截图比较均为零差异。源码包、AAR 和 POM 检查通过。零引用、少量引用与显式全保留三组在 APK 和 AAB 中核对了 DEX，未引用哨兵的类及缓存字段在前两组均已移除。公开门禁由 CI 重跑，内部证据保存在本地。

## 5. Phase 2 · 网页选图与 Android 验收

### [x] P2-01 图标清单和调试索引（依赖 P1-04a、P1-05、P1-06）

- **RED** 对启用的 pack 比较 Kotlin、manifest 与调试索引的 iconId 集合。覆盖同名不同样式、未知 ID、删图、禁用 pack 和失败后重跑。加入私有条目，验证索引按构建范围隔离。
- **GREEN** 从同一生成结果写入 `build/generated/iconkit/manifest.json` 与 `sample` 的调试索引。清单记录 pack、样式、iconId、来源版本与相对路径、viewport、默认尺寸、颜色模式、描边能力及 Kotlin 引用。示例范围按 pack 配置，内部构建可启用私有 Custom。
- **REFACTOR** 复用 P1-04a 的增删测试。校验索引与 AAR 构建分离，删除或禁用 pack 后清理其示例记录。

### [x] P2-02 Android 选图与 Kotlin 复制（依赖 P2-01）

- **RED** 用 Compose UI 测试覆盖搜索、样式和 pack 筛选、空结果、加载错误和复制。用同名 outline、filled 样例确认引用路由正确。
- **GREEN** 实现惰性图标列表和详情。复制属性引用或 `Icon` / `ColorIcon` 调用，附上必要 import，用外部 Android fixture 编译摘录。
- **REFACTOR** 将清单访问和 UI 状态分开。验证快速切换后仍展示当前图标，记录大清单下的列表渲染情况。

### [x] P2-03 真实 Android 图标预览（依赖 P0-02、P2-01）

- **RED** 截图覆盖默认尺寸、`48×24` 的 2:1 比例、明暗背景、单色 tint 和动态描边。用不同颜色的样例验证实际绘制的是索引命中的 `ImageVector`。未知 ID 显示明确状态。
- **GREEN** 在 `sample` 渲染生成的 `ImageVector`，提供尺寸、背景及适用的 tint、描边调参。并排显示 Tabler 与 Custom，验证对齐与笔画。多色 pack 接入后扩展保色用例。
- **REFACTOR** 用同一个绘制入口支撑示例与样本回归，测量选定 pack 的示例 APK 规模，并检查调试索引不进入图标库 AAR。

### [x] P2-04 回归报告复核（依赖 P1-07a、P2-02、P2-03）

- **RED** 用带已知绘制差异、报告缺失、参数不匹配和过期报告的样例，验证证据和质量状态对应当前图标与版本。
- **GREEN** 读取 P1-07a 的报告，按 iconId 展示固定参数的参考、Android 截图和差值证据。显示其参数与环境，可按状态筛选。实时调参独立运行。
- **REFACTOR** 复用报告标识约定，确认私有回归证据仅供内部验收。CI 保存可复核的 JSON 和 PNG。

### [x] P2-05 按发布版本生成网页选图目录（依赖 P2-01、P1-07b）

- **RED** 从本地 Maven 发布两个版本的 Tabler outline fixture，其中一个少一枚图标。比较各版本索引的 `iconId` 和 Kotlin 引用集合与各自生成的公开 API。覆盖错误坐标、重复条目、缺失缩略图、非方形缩略图，以及公开导出中混入私有 Custom 的反例。
- **GREEN** 从与 AAR 同次生成的 manifest，在 `build/generated/iconkit/` 下导出 `catalog/v1/<group>/<artifact>/<version>/index.json`，写入 schema、准确 Maven 坐标、完整条目、Kotlin 引用及 import。通过 `resvg` 生成可独立请求的 PNG，保留画布比例。公开目录按授权范围生成，并附带适用声明。私有 Custom 输出到内部目录。
- **REFACTOR** 重用收录清单和版本记录。相同发布输入可重建相同目录，两个版本可并存。核对索引和预览图位于开发工具产物目录。

### [x] P2-06 在业务项目内启动网页选图（依赖 P2-05）

- **RED** 外部 App 从临时 Maven 仓库解析插件 marker 和 AAR。fixture 通过版本冲突让声明版本与解析版本不同，并包括传递 pack、有 flavor 的配置、缺失目录、目录版本不符、私有 Custom 只查本地和只引入其中一个样式的用例。浏览器测试记录网络请求，验证全量目录可搜索且仅请求当前可见的缩略图。将复制的引用及 import 放回外部 App 编译，覆盖两个样式的同名扩展属性需要导入别名的情形。
- **GREEN** 实现 `gradle-plugins/iconkit-picker`，将已构建的 `preview/web-host` 静态页面打包到插件 JAR。在外部 App 的 `:app:iconkitPicker` 任务中读取 `releaseRuntimeClasspath` 解析结果，支持 `-PiconkitPickerConfiguration` 指定配置和 `-PiconkitPickerCatalogDir` 指定目录。在 `127.0.0.1` 启动服务、打开浏览器并打印地址。按坐标查本地目录，公开包可获取对应的静态站点目录。实现名称、pack 和样式筛选、按需加载缩略图及复制 Kotlin 引用与去重后的 import，名称冲突时使用别名。缺少精确版本目录时报告对应坐标。
- **REFACTOR** 比较应用插件前后的外部 release 运行时依赖、APK/AAB 和 R8 裁剪证据。验证 `assembleRelease` 和 `bundleRelease` 无需访问选图目录，且产物与运行时依赖中没有插件、网页、索引或缩略图。记录从业务项目启动及停止的命令，覆盖没有 Node 或 IconKit 源码的消费环境。

### [x] P2-07 网页渲染证据复核（依赖 P2-06、P5-01）

- **RED** 请求目录之外的图标、非允许的文件、不同源哈希或上游版本的证据。打开图标前验证无对比资源请求，缺少报告时显示原因。用 12 与 13 级差异验证热力图的阈值分色。
- **GREEN** 复用全量或定向 Android 像素报告，支持并排、洋葱叠图和热力图。页面显示报告的渲染尺寸、采样、差异计数和结果。按已解析包目录匹配报告并保持 Custom 的本地路径独立。
- **REFACTOR** 用同一对回归 PNG 切换三种视图；网页的热力图只用于定位，门禁沿用报告里的原始判定。

**阶段出口。** 内部示例 APK 能展示真实 Android 渲染和像素报告。仓库外 App 从本地 Maven 接入后能用命令启动网页，搜索已引入 pack 的全部图标，按需加载缩略图，并复制可编译的 Kotlin 引用。业务 release 产物通过开发工具隔离和 R8 回归。

**验证记录。** Phase 2 门禁和 Android API 35 模拟器上的 Compose 测试通过。外部 Android App 通过 Maven 插件 marker 启动选图，搜索 6,898 条 Tabler 记录，按需请求缩略图。剪贴板生成的跨样式 Kotlin 别名通过外部编译。启用插件前后的 release APK 哈希一致，APK 和 AAB 均通过开发资源隔离检查。

## 6. Phase 3 · Lucide 与 Phosphor

### [x] P3-01 Lucide outline（依赖 Phase 1 与 P2-01）

- **RED** 断言 Lucide 与 Tabler 可通过同名图标分别寻址，元数据可追踪，路径、圆角描边和动态线宽与 SVG 对照一致。验证 ISC 与 Feather 来源 MIT 版权的完整文本进入发布物。
- **GREEN** 配置 `assets/upstream/lucide/icons` 与 `iconkit-lucide`。生成搜索标签、Kotlin 属性及实际启用的预览数据。增加 Tabler、Custom、Lucide 混排样例。
- **REFACTOR** 复用通用 pack 枚举与命名逻辑。只有上游特有的元数据格式需要独立读取规则。

### [x] P3-02 Phosphor 六字重（依赖 P3-01）

- **RED** 测试六个字重可独立启用与消费，共同图标名在不同字重下可区分。验证 duotone 单层 `fillAlpha = 0.2f`、重叠组透明度拒绝、`fill` 变体以及 viewport 比例正确。
- **GREEN** 接入 `thin`、`light`、`regular`、`bold`、`fill`、`duotone` 六个 pack。实现 manifest 字重过滤和独立 Maven 依赖。使用真实素材比较填充和透明度渲染。
- **REFACTOR** 用共同的字重配置和 fixture 矩阵覆盖各样式。验证禁用某字重后仅移除对应输出，消费者仅获得选中的 pack。

**阶段出口**：Lucide 与 Phosphor 配置可独立启用。Android 编译、许可文件、样本截图与现有 Tabler API/R8 回归通过。

**验证记录。** `pwsh -File scripts/check-phase3.ps1 -IncludePrivate` 完成 Phase 0–3 回归。Lucide 1.88.0 生成 2,181 枚图标，Phosphor v2.0.8 六个字重各生成 1,248 枚。Lucide 圆角描边及 Phosphor Fill、Duotone 三组 Android Compose 与 resvg 对照均为零差异。独立消费工程分别编译每个字重并检查运行时依赖，同时验证七个新包的 AAR、源码包、POM 和许可证。报告位于 `build/reports/iconkit/phase3/`。

## 7. Phase 4 · 多色、品牌与旗帜

### [x] P4-01 多色与渐变模型（依赖 P1-03、P1-07a、P2-03）

- **RED** 覆盖多色路径、路径顺序、重复及半透明 color stops、线性/径向渐变、`userSpaceOnUse`、`objectBoundingBox`、节点与渐变 transform、spread 方法和越界裁切。用椭圆渐变、偏心径向渐变、非等比描边变换及组合透明度建立正反例。
- **GREEN** 显式映射可等价表达的 SVG 渐变到 `Brush`。对无法保持视觉的形态输出可定位失败或按 pack 规则排除。验证 Android 上标准 `Icon` tint 可用于单色，`ColorIcon` 保留多色。
- **REFACTOR** 用 Android Compose 与 resvg 对照验证变换和透明度，再整理空间变换与颜色表示的共享逻辑。

### [x] P4-02 Lobe Icons 与 Devicon（依赖 P4-01）

- **RED** 验证 Lobe 静态 SVG 包的稳定 tag 选择，fixture 包含仓库级 Vue Release、预发布 tag 和多个静态 SVG 版本。覆盖 Lobe mono/color、渐变和组合版排除，以及 Devicon `original/plain`、`wordmark` 排除和 `line` 变体策略。断言筛选、同名冲突与许可来源。
- **GREEN** 从 `assets/upstream/lobe-icons/packages/static-svg/icons`、`assets/upstream/devicon/icons` 接入，并生成显式排除报告。按变体验证色彩模式与 `Icon` / `ColorIcon` 调用。对 Lobe 使用静态 SVG 包的 tag。
- **REFACTOR** 复用 glob 与变体分类逻辑，保存明确的收录原因、受限素材排除原因和具有多色渐变的真实基线。

### [x] P4-03 theSVG 逐项授权和渐进接入（依赖 P4-01）

- **RED** 用许可 fixture 验证有据可查的 MIT、Apache-2.0、CC0 项目，逐项检查所需声明。测试 `Fair Use`、`Proprietary`、未知授权、许可变化及专门许可的 UI 图标不会进入生成源码、示例与 Maven 产物。
- **GREEN** 在 `assets/upstream/thesvg/public/icons` 上建立逐图标收录清单，记录源路径、正式版本与 commit、版权、许可及声明文件。只收录已核实可再分发的资产。发布前复查品牌指南与第三方来源声明。
- **REFACTOR** 把授权分类和 SVG 特性分类独立测试，按清单扩容，停用或删除条目时同时清理 catalog 和快照。

### [x] P4-04 flag-icons、非方形与 clipPath（依赖 P4-01）

- **RED** 验证 `4:3` 和 `1:1` 独立编译。覆盖 `640×480 → 32.dp × 24.dp`、`512×512 → 24.dp × 24.dp`，缩放后比例与旗面构图一致。裁切样例覆盖嵌套、路径变换、多个裁切形状及填充规则。对无法表达的裁切语义测试拒绝。
- **GREEN** 配置 `assets/upstream/flag-icons/flags/{4x3,1x1}`。将支持的 clipPath 映射为保留语义的 Compose group。使用复杂国徽做 Android Compose 与 resvg 像素对照，每个包包含上游 MIT 文本。
- **REFACTOR** 共享常规 viewport 与裁切代码。用多尺寸截图检查 4:3 宽高比和边缘裁切。旗帜和品牌样本两侧同时使用三倍超采样，平均还原至 `8×` 画布，以 P1-07a 的门限和分母进行比较，保留原始截图。

### [x] P4-05 优化与 JVM 方法上限（依赖 P4-01、P4-04）

- **RED** 固定未优化渲染基线。测试临界精度、0.01 微偏移、透明重叠与 `EvenOdd` 镂空。分别构造需分段的一条长路径和含数百至数千条短路径的图标。对短路径用交错填充与裁切组验证绘制顺序、群组作用域与 JVM 方法的 `Code` 长度。
- **GREEN** 验证等价后启用 H/V 简写和数值格式优化。长路径用 `PathBuilder` helper 在同一条路径追加指令。大量短路径用 `ImageVector.Builder` helper 按绘制顺序追加，保留各路径与 group 裁切边界。以默认 400 指令作为拆分起点，检查实际编译与 helper 字节码大小。仅在能保持绘制等价时合并路径。
- **REFACTOR** 将优化前后的像素回归和 Kotlin 体积纳入构建报告。调整阈值或优化策略时保持 API 快照与所有渲染基线通过。

**阶段出口**：Lobe、Devicon、theSVG 和两种旗帜比例均有可消费的 Android AAR。许可清单与产物逐项对应。最复杂样本通过 JVM 方法长度和像素检查。

**验证记录。** `pwsh -File scripts/check-phase4.ps1 -IncludePrivate` 执行 Phase 0–4 回归。新增 Lobe 621 枚、Devicon 1,060 枚、两种旗帜比例各 270 枚以及逐项审核的 theSVG 旗帜 3 枚。检查各包的 AAR、源码包、POM 和许可声明，并在仓库外 Android 工程消费五个新包。OpenAI 和 Bing 的单色与多色分类在清单和选图目录中一致。伯利兹和墨西哥样本的最大 JVM 方法为 7,648 字节。合成图标验证长路径和多路径 helper、裁切顺序、半透明叠加和 EvenOdd 镂空，优化前后为零像素差，Kotlin 源码从 258,966 字节降至 199,736 字节。阶段报告位于 `build/reports/iconkit/phase4/`，优化对照位于像素报告的 `generated-shape/optimization.json`。

## 8. Phase 5 · CI 全量回归、公开发布与动态扩展

### [x] P5-01 全量像素调度与清单回填（依赖 P1-07a、P2-01）

- **RED** 验证分包任务缺失、重复结果、渲染错误、过期报告与同名图标的跨 pack 归属。用期望 ID 集合检查漏跑。测试公开 manifest 与公开报告不会引用私有资产。
- **GREEN** 按 pack 调度所有启用图标，复用 P1-07a 的像素比较器。使用 iconId、源 SHA、生成器版本、渲染参数与基线版本匹配结果，合并质量字段到 manifest。分别记录未运行、过期与渲染出错。保存 PNG 和 JSON 供 CI 下载和内部复核。
- **REFACTOR** 使任务可分片重试。合并结果能复现，报告可按质量状态排序和筛选。

默认每个图标只生成一次 Compose 截图。全量任务保留 Paparazzi 原始分辨率，采样倍数最高为 8，画布长边最多 4096 像素，两侧以相同倍数平均还原到 `8×` 画布后按 0.5% 门槛判定。用 4:3 伊朗旗帜和宽幅 Lobe 标志验证采样、截图尺寸与差异比例。排查时可运行 `pwsh ./scripts/check-pixels.ps1 -Pack devicon -IconList <图标-ID-清单.json> -CollectOnly -Diagnostics`，补充透明截图、局部颜色差和轮廓距离。清单是由 `iconId` 字符串组成的 JSON 数组。断线、偏移和渐变透明度的定向测试独立启用这些诊断。

### [x] P5-02 上游候选与持续集成（依赖 P1-01、P5-01、Phase 4）

- **RED** 用临时正式 tag 模拟新增、删除、重命名、视觉变更、许可证变更与只改 README，并覆盖无 GitHub Release 时选择稳定 tag。验证两个 PowerShell 7 进程并行同步同一候选检出时保留各自成功写入的记录，失败可安全重试。用过期缓存和漏跑样例验证质量门禁。
- **GREEN** PR 运行确定性生成、单测、API 差异、代表性像素比较和 Android 示例构建。候选升级流程以变动图标为重点检查，定时和发布前跑所有启用图标的自动像素回归。按 pack 切分大任务，聚合预期/实际图标数量、许可变更与失败报告，验收通过后合入候选锁文件。
- **REFACTOR** 缓存按锁文件、配置、生成器、工具链、截图环境和目标命中。保留失败详情、PNG 与差值证据。人工接受基线更新时审阅变更像素和公开 API。

### [x] P5-03 Maven Central 与公开选图目录发布（依赖 P1-07b、P2-06、P5-02）

- **RED** 用测试仓库演练缺 LICENSE、错误坐标或 metadata、重复版本和发布中断。使用私有覆盖 fixture 检查公开 AAR、源码包、依赖元数据及选图目录的资产归属。覆盖插件 marker 丢失、已发布 AAR 的同版本目录缺失和缩略图缺失。
- **GREEN** 验证 `io.github.jinghu-moon` 命名空间。按公开 pack 白名单组装 Android AAR、源码、签名、POM 和许可证。`kit-custom` 限本地或私有 Maven。发布独立的选图插件及 marker，在 `catalog` 分支发布公开 pack 的精确版本目录与缩略图，由 GitHub 的原始文件 HTTPS 地址提供。用仓库外 Android 工程重新解析实际坐标、启动网页并验证引用可编译。Release Notes 记录上游 tag、commit、公开变更、已验证的 Android 消费工具链和 SDK 要求。
- **REFACTOR** 将打包检查、发布和上线查询分离。记录产物清单、校验及已发布 Maven 版本的修正流程。

### [x] P5-04 动态图标模块（依赖 Phase 1）

- **RED** 用 Compose 测试时钟验证动画状态、首帧、终态、可取消、重复触发、卸载，以及关闭动画时的静态表现。测试内容描述、动画依赖隔离与静态端发布产物。
- **GREEN** 在 `kit-animated` 以静态 `ImageVector` 提供常用的旋转、缩放、透明度和受支持的路径微交互。可选的 AVD 与 Lottie 作为独立扩展任务，分别补齐平台兼容、许可、输入和发布验收后再启用。SVG 动画仍由静态管线预检。
- **REFACTOR** 统一动画状态与入口。验证 Android 侧的动画表现和静态 pack 的 R8 与依赖图。

**阶段出口**：全量回归有可追踪结果。上游同步能给出增改删、许可变化和像素证据。仓库外 Android 工程验收公开 AAR、选图插件及匹配版本的网页目录，动画可独立引入。

**发布前验证记录。** 本地 `0.1.0-rc.4` 使用临时 OpenPGP 密钥演练打包，校验 86 个签名、516 个 Central ZIP 条目及 19,426 条 SHA-256。仓库外 Android 工程从暂存仓库解析精确版本，生成 APK 和 AAB，运行浏览器选图并编译复制的 Kotlin。隔离暂存夹具验证了错误 Maven 坐标、缺少许可证、插件 marker 缺失、同版本目录索引缺失、缩略图缺失及构建中断的拦截，恢复后同版本重试成功。

候选演练识别新增、删除、重命名、修改和许可变更，3 枚变动图标均通过截图比较。仅修改 README 时，资产校验和一致，增量生成命中全部缓存。theSVG 的两个分片覆盖全部 3 枚图标，按该 pack 严格合并通过。按全量清单合并同一批报告时，门禁因缺少其余 18,788 枚图标的结果而失败。

本地暂存产物的 33 个 AAR 和源码包、35 个 Maven 元数据文件、14 个选图目录及公开清单均通过私有资产检查。上线后可运行 `pwsh -File scripts/check-phase2.ps1 -PublishedVersion 0.1.0`，由独立 Android 工程从 Maven Central 解析依赖，再通过插件默认的公开目录地址验收选图。暂存模式已复验 APK、AAB、浏览器选图和 Kotlin 片段编译。

本地全量门禁覆盖 14 个公开 pack 的 18,791 枚图标，18,633 枚为 `pass`，158 枚为门槛内的 `warn`，无失败、渲染错误、缺失或过期结果。公开报告位于 `regression/pixel-diff/build/reports/iconkit/full/public/phase5-release-gate/shards-1/manifest.json`。私有 Custom 的 19 枚图标在同一渲染配置下全部通过。`kit-animated` 在 API 35 模拟器上通过 Compose 动画仪器测试，静态 pack 的发布 POM 保持动画依赖隔离，APK 与 AAB 的三组 R8 对照通过。

GitHub Actions 的 28 个渲染分片和严格合并均通过。云端报告中 18,791 枚图标的 ID、源文件 SHA、判定和差异比例与本地一致。对应提交的 Phase 0–4 完整检查在本地复跑通过。[全量像素回归](https://github.com/jinghu-moon/iconkit/actions/runs/47744704724)

Android 工作流按阶段执行后，Phase 0–4 及证据上传全部通过，覆盖 Rust 测试、Android 样例、发布产物、R8、浏览器选图和仓库外消费。[Android 工作流](https://github.com/jinghu-moon/iconkit/actions/runs/47763337551)

`0.1.0` 未签名候选核对了 19,339 条 SHA-256，包含 16 个 AAR、18 个 POM 和 14 个公开选图目录。16 个 AAR 的类文件和 Kotlin 模块元数据与 `0.1.0-rc.4` 一致。因渲染输入、上游锁文件和完整公开清单逐项一致，本次复用全量像素结果。仓库外 Android 工程重新构建 APK 和 AAB，安装选图插件前后的 APK 哈希一致，浏览器测试和复制的 Kotlin 编译均通过。公开目录提交已本地打包，包含 18,791 张缩略图。

**正式发布。** `0.1.0` 使用正式 OpenPGP 密钥签名，86 个签名均通过验证。Central 要求 `iconkit-animated` 的 POM 显式声明 `animation-core` 版本，发布配置从 Compose BOM 的运行时解析结果写入 `1.13.1`，暂存脚本检查该字段。两批部署均已达到 `PUBLISHED`。从 Maven Central 下载的 18 个 POM、16 个 AAR 和选图插件 JAR 均与本地 SHA-256 一致。`check-phase2.ps1 -PublishedVersion 0.1.0` 通过仓库外 APK/AAB 构建、公网选图目录检索、4 项浏览器测试和复制的 Kotlin 编译，并确认应用 APK 哈希在加入选图工具后保持一致。[GitHub Release](https://github.com/jinghu-moon/iconkit/releases/tag/v0.1.0) · [Maven Central](https://central.sonatype.com/artifact/io.github.jinghu-moon/iconkit-tabler-outline/0.1.0)

## 9. 阶段检查与执行命令

以下命令按任务落地后运行，命令中的 Gradle 任务名应随其实现记录在项目文档中。PowerShell 用 `.\gradlew.bat`，POSIX Shell 用 `./gradlew`。

| 检查 | 运行方式 | 结果 |
| --- | --- | --- |
| 重放 Tabler 上游 | `pwsh -File scripts/sync-upstream.ps1 -lib tabler -Sparse` | 按锁记录重建并校验 |
| 发现 Tabler 候选 | 从独立候选检出根目录运行 `pwsh -File scripts/sync-upstream.ps1 -lib tabler -Sparse -Update` | 查正式 Release，核对候选 tag、SHA 与资产校验和 |
| Rust 正反例与快照 | `cargo test --locked --manifest-path tools/icon-gen/Cargo.toml` | 有效 SVG 生成通过，无效特性可定位失败 |
| 生成与 Kotlin 集成 | Gradle 的图标生成、Android AAR 编译和 API 快照任务，分别运行全量和指定 pack | 工具链可复现，输出一致，局部运行有归属 |
| 外部消费 | `publishToMavenLocal`，外部业务工程运行 release 构建 | 预期版本从 Maven 解析，R8、截图与 POM 证据齐全 |
| Android 示例 | 构建 `sample` 调试 APK，运行 Compose UI 测试并在设备或模拟器检查 | 选图、真实 Compose 渲染和回归报告可用 |
| 业务网页选图 | 仓库外 Android App 运行 `.\gradlew.bat :app:iconkitPicker` | 命中实际包版本，整包可搜索，缩略图按需加载，复制代码可编译 |
| 全量发布门禁 | 运行像素回归、许可和发布产物检查，并验证 Maven 消费 | 审阅报告、APK、AAR 和上游说明 |

| 阶段 | 可追踪产物 |
| --- | --- |
| Phase 0 | 工具版本与 SDK 要求、两个独立依赖的编译样例、仓库外 Maven 消费与 release R8 记录、截图 PNG |
| Phase 1 | Tabler/Custom 全量生成报告、API 快照、许可、Android PNG/R8 产物、外部消费记录 |
| Phase 2 | manifest、示例 APK 和回归证据、选图插件及 marker、版本化目录、外部启动和按需加载测试记录 |
| Phase 3 | Lucide 和六个 Phosphor pack 的许可、样式快照及消费记录 |
| Phase 4 | 品牌逐资产许可清单、排除依据、渐变与裁切基线、复杂图标字节码报告 |
| Phase 5 | CI 像素报告及发布证据、上游增改删清单、Maven 与公开选图目录消费记录、独立动画模块的测试报告 |
