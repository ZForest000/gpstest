# 架构说明

GPS Debug Tool 采用 **Clean MVVM** 与 **单向数据流**。单 Activity（`MainActivity`），无 Fragment；UI 为 Jetpack Compose + Material 3。

## 分层

```
数据层 ──→ 领域层 ──→ 表现层
(数据源、     (仓库接口、    (ViewModel +
 持久化、      模型、工具)     Compose UI)
 验证器)
```

| 层     | 包路径                                             | 职责                                              |
| ------ | -------------------------------------------------- | ------------------------------------------------- |
| 表现层 | `ui/`、`viewmodel/`                                | Compose 屏幕/组件、密封 UI 状态、`StateFlow` 收集 |
| 领域层 | `domain/model`、`domain/repository`、`domain/util` | 模型、仓库接口与实现、DOP 等纯逻辑                |
| 数据层 | `data/source`、`data/local`、`data/validator`      | 平台回调、下载、DataStore、文件、校验             |
| 服务   | `service/`                                         | WorkManager（如 `AGpsUpdateWorker`）              |

依赖方向：表现层 → 领域层 → 数据抽象；平台细节留在 data 实现中。

## 依赖注入

**手动 DI**，无 Hilt / Dagger / Koin。

- `GpsTestApplication` 持有惰性创建的 `AppDependencies`，是唯一的应用级手动 DI 组合点。
- `AppDependencies` 惰性缓存现有的 GNSS、卫星历史、应用设置、外部 GPS 星历和 A-GPS 依赖链。
- 通过 `ViewModelProvider.Factory` 注入：
    - `SatelliteViewModelFactory`
    - `AGpsViewModelFactory`
    - `SettingsViewModelFactory`
    - `NmeaViewModelFactory`
    - `NavigationMessageViewModelFactory`
- `MainActivity` 的 Factory 与 `AGpsUpdateWorker` 都从同一个应用组合根读取依赖，不再自行构造依赖链。

约定：接口无后缀（如 `GnssAcquisitionSession`），实现类加 `Impl`。

## 状态管理

ViewModel 内 `MutableStateFlow`，对外只读 `StateFlow`。典型密封状态：

- `SatelliteUiState`：`Loading` → `PermissionRequired` → `Success(...)` → `Error(message)`
- `AGpsUiState`：`Idle` → `Downloading` → `Injecting` → `Success(message)` → `Error(message)`

错误：数据源/仓库多用 `Result<T>`；ViewModel 在协程中 `try/catch` 并映射到密封错误态。

## 核心数据管道

### GNSS（实时卫星与定位）

```text
GnssPlatformSourceImpl：状态、测量、位置、气压、可选 dumpsys
        ↓ 单次注册 callbackFlow
GnssAcquisitionSessionImpl：按订阅共享，最后一个订阅者离开时注销
        ├─ 每次 Measurements → GnssMeasurementEpoch（不采样、不重放）
        │      ├─ `SatelliteRecordingSession` → RinexSessionRecorder
        │      └─ PositioningSession → 选择星历 → 构造观测 → 后台解算
        └─ GnssEventFusion → GnssData → GnssRepositoryImpl.sample(250 ms)
               └─ SatelliteMonitor → 分组、DOP、TTFF、趋势、历史快照 → Compose

NMEA、导航电文和天线回调各自按需共享；导航电文同时供定位模块和电文页面使用。
```

- **版本与权限**：保留最低 API 24；24–29 使用显式主线程 Handler / Looper，30+ 使用 Executor，Android 11 的原始测量使用 AndroidX 兼容入口。API 26 前不读取状态频率，缺少可选测量不阻断基本状态。`java.time` 由核心库脱糖支持。一次请求精确和大致位置，只有精确授权可启动 GNSS；MainActivity 统一派发变化，重复授权不重启，撤销时停止监听。显式重试建立新会话并清空定位、趋势、能力实测和 TTFF，保留待导出的 RINEX 缓存。
- **时间与背压**：平台队列有界（256）；共享流缓冲 128 项、满时挂起。测量回调不能阻塞主线程，平台队列满时报告数据可能不完整并终止采集，而不是静默覆盖。仅测量事件建立原始历元，因此第一帧状态之前的测量也能记录，不受后续位置、气压和 dumpsys 刷新干扰。每批用 GPS 纪元 + TimeNanos − FullBiasNanos − BiasNanos − 闰秒转为 UTC；缺完整偏差或闰秒时用本批回调接收 UTC，不跨硬件跳变推算。诊断页和导出头标明降级与跳变计数。TTFF、60 秒信号窗口和快照节流各用单调时钟。
- **信号与卫星**：测量以星座、SVID、载波频率、可用跟踪码标识。状态只合并双向唯一的候选；缺频率或码时不把同一观测复制到多条状态。列表、趋势、历史明细与导出保留多信号，概览计数、历史汇总和 DOP 按卫星去重。
- **定位**：仅接收信号明确的 GPS L1 C/A，每颗卫星最多一个观测。按观测时刻、GPS 周、Toe/Toc 与来源选择星历，实时电文和外部缓存独立保存；过期缓存不能覆盖有效实时星历。API 24–28 或未上报跟踪码的设备仍可显示卫星，但不会假定信号为 C/A。
- **职责**：`SatelliteViewModel` 组合监控、记录、定位三项会话，透传只读状态。监控会话统一拥有所有监听子任务；能力探测与信号趋势只持有本轮证据和不可变的历史快照。

### A-GPS（XTRA 请求和观测）

前台与 WorkManager 都从应用组合根取得同一个 `AGpsRepositoryImpl`。仓库在同一互斥区内完成命令、历史、自动更新时间和状态的按序提交。下载验证只能说明收到的内容符合格式；通过 URL 发出的 `sendExtraCommand` 返回 true 仅表示命令已提交，不能证明芯片采用了文件。精确授权后可主动观察接收机，观测有时效且不能证明与某条命令存在因果关系。

Worker 在未启用时跳过，命令提交失败时按策略重试；命令已提交但历史保存失败则独立报告，不以补记为由重新发命令。

### 历史快照

`SatelliteRecordingSession` 只维护一个 Room 历史流。手动保存、自动保存、删除和清空不再增加订阅；读写失败可重新读取持久状态，不重放结果不确定的写入。

`SatelliteHistoryPersistence` 负责旧 DataStore JSON 兼容、Room 导入与保留策略。合法空数组可以推进迁移，外层或明细损坏则保留原文且不标记完成，后续访问可重试。Room 条目与完成标记在同一事务中提交；旧标记回写失败时仍可读取 Room，下次只补写标记。Room v1→v2 仍为显式非破坏性迁移。

### 文件导出

CSV、NMEA、RINEX 共用 `FileShareExporter`，在 IO 调度器完成格式化、缓存写入和 FileProvider URI 生成，回到主线程打开系统分享。诊断页仅观察数量，点击后才取一次最多 7,200 历元的一致快照。RINEX 3.04 使用 UTC（时间系统代码 GLO），按卫星合并多频观测、按星座生成实际信号列；不明频率或跟踪码不猜测，全部不支持时提示而不生成空文件。

### 回归验证

- `GnssPipelineReplayTest` 以真实会话、仓库、ViewModel 和记录器验证：一次平台订阅；在观测 1 后插入位置与 dumpsys，再于同一采样窗口发出观测 2 和 3，记录顺序为 1、2、3；定位处理三次；连续保存 20 次仍只有一个历史订阅；撤权后释放采集。
- 另外覆盖多频到达顺序、模糊匹配、时钟跳变、缓存晚到、前后台命令与清除竞态、迁移失败重试、导出空数据和写入错误。
- JVM 回放和 APK 构建不能替代 API 24/29/30/31+ 设备授权、GNSS 硬件、外部 RINEX 解析器和大容量分享的实机验收。

## 导航

`MainActivity` + Navigation Compose + `ModalNavigationDrawer`，共 11 个目的地：

- **Overview**（`SatelliteOverviewScreen`）— 概览
- **SatelliteListScreen** — 实时卫星列表（定位中 / 可见 / 搜索中）
- **SkyChartScreen** — 交互式天空图
- **PositioningScreen** — GPS L1 C/A 本地定位与伪距
- **ReceiverDiagnosticsScreen** — DOP/TTFF/时钟/能力/电文/天线，RINEX 导出
- **HistoryScreen** — 历史快照
- **NmeaScreen**、**NavigationMessageScreen**、**AGpsManagerScreen**、**HelpScreen**、**SettingsScreen**

屏幕均位于 `ui/screens/`，按功能分子目录（`satellite/`、`skychart/`、`diagnostics/` 等）。

## 关键目录（精简）

```
app/src/main/java/com/example/gpstest/
├── GpsTestApplication.kt     # Application 入口，持有应用级组合根
├── AppDependencies.kt        # 惰性缓存的应用级依赖组合
├── MainActivity.kt           # Activity 入口、权限、导航；消费应用组合根
├── viewmodel/                # SatelliteViewModel, AGpsViewModel, …
├── domain/
│   ├── model/
│   ├── repository/           # 接口 + Impl 同包
│   └── util/                 # 如 DopCalculator
├── data/
│   ├── source/               # GNSS / A-GPS / Shizuku 等
│   ├── local/                # DataStore、文件
│   └── validator/            # XtraDataValidator
├── service/                  # AGpsUpdateWorker
└── ui/
    ├── screens/
    ├── components/
    └── theme/
```

## 测试范围

| 优先覆盖         | 说明                                                 |
| ---------------- | ---------------------------------------------------- |
| **domain**       | 模型计算属性、`DopCalculator`、解析/导出等纯逻辑     |
| **ViewModel**    | 状态机、TTFF、信号历史缓冲、调度入口等可测路径       |
| 部分 data 纯逻辑 | 如校验器、codec、无完整 Android 运行时依赖的下载逻辑 |

| 通常不单测                                  | 说明                            |
| ------------------------------------------- | ------------------------------- |
| 完整 UI / Compose 屏幕                      | 无强制 UI 测试基线              |
| 强依赖 LocationManager 的 DataSource 全链路 | 平台回调集成                    |
| `AGpsUpdateWorker` 端到端                   | 由编排逻辑与 VM/Repo 测间接覆盖 |

测试框架：JUnit 4 + MockK + Turbine + kotlinx-coroutines-test + OkHttp MockWebServer；命令：`./gradlew test`。命名与包镜像约定见 [CONTRIBUTING.md](../CONTRIBUTING.md)。

## 设计原则（摘要）

1. **单向数据流**：平台 → Flow → Repository → ViewModel → UI
2. **接口 + 实现**：便于替换数据源与单测
3. **无状态 Compose**：状态提升到 Screen / ViewModel
4. **Result + 密封状态**：可预期的加载/成功/失败
5. **后台可靠任务**：A-GPS 定时更新走 WorkManager

更细的命令、权限与文件职责见根目录 [AGENTS.md](../AGENTS.md) 与 [README.md](../README.md)。
