# 仓库指南

## 项目概述

Android GPS 调试工具，用于实时 GNSS 卫星监控和 A-GPS 管理。支持 GPS、GLONASS、Galileo、北斗、QZSS 和 SBAS 星座。功能包括天空图、DOP 计算、TTFF 追踪、A-GPS XTRA 下载/注入、卫星历史快照、GPS L1 C/A 本地定位、RINEX 3.x 导出、导航电文解析、天线相位中心信息，以及可选的 Shizuku/root 诊断。

**语言**: Kotlin 2.1.0 | **UI**: Jetpack Compose (BOM 2024.10.01) + Material 3 | **Min SDK**: 24 | **Target SDK**: 35 | **Java 17** 目标

## 架构与数据流

**模式**: Clean MVVM，单向数据流。单 Activity，无 Fragment。

```
数据层 ──→ 领域层 ──→ 表现层
(数据源、     (仓库接口、    (ViewModel +
 持久化、      模型、工具)     Compose UI)
 验证器)
```

**核心数据管道**:

- **GNSS**: Android 平台回调 (GnssStatus + GnssMeasurements + Location + 气压计) → `GnssPlatformSourceImpl` 中的 `callbackFlow` 合并 → `GnssAcquisitionSession`（`shareIn` 多播为 `SharedFlow<Result<…>>`，统一错误包装）→ `GnssRepositoryImpl` → `SatelliteViewModel` / `NavigationMessageViewModel` / `NmeaViewModel` → `StateFlow` → `collectAsState()` → UI
- **A-GPS**: 用户操作 / WorkManager 触发 → `AGpsViewModel` → `AGpsRepositoryImpl` 编排下载 (OkHttp) → 验证 (`XtraDataValidator`) → 注入 (`LocationManager.sendExtraCommand`)。多 URL 回退：用户 URL → 3 个 Qualcomm izatcloud 默认地址。
- **历史**: `SatelliteViewModel.maybeSaveSnapshot()` 按设置间隔定时触发（默认 60 秒）→ `SatelliteHistoryRepositoryImpl` → `SatelliteHistoryPersistence`（Room 主存储，首次启动从旧 DataStore JSON 一次性迁移，带互斥锁与保留策略）→ `StateFlow` → `HistoryScreen`

**状态管理**: ViewModel 中使用 `MutableStateFlow`，对外暴露为只读 `StateFlow`。UI 使用密封状态：
- `SatelliteUiState`: Loading → PermissionRequired → Success(...) → Error(message)
- `AGpsUiState`: Idle → Downloading → Injecting → Success(message) → Error(message)

**依赖注入**: 通过 `ViewModelProvider.Factory` 手动 DI。无 Hilt/Dagger/Koin。`GpsTestApplication` 持有应用级 `AppDependencies`（集中惰性创建 + 工厂函数）；`MainActivity` 的 Factory 和 `AGpsUpdateWorker` 都从该组合根取得既有依赖。

**错误处理**: 仓库和数据源中全面使用 `Result<T>`。ViewModel 协程作用域内 `try/catch` 配合密封错误状态。A-GPS 下载支持多 URL 回退。WorkManager 指数退避重试。

## 导航

单 Activity (`MainActivity`) + Navigation Compose + `ModalNavigationDrawer`。11 个目的地：

- **Overview** (`SatelliteOverviewScreen`) — 概览
- **Satellite List** (`SatelliteListScreen`) — 实时卫星列表，按状态分组（定位中 / 可见 / 搜索中）
- **Sky Chart** (`SkyChartScreen`) — 交互式天空图（北向上、缩放/平移、冻结）
- **Positioning** (`PositioningScreen`) — GPS L1 C/A 本地定位与伪距
- **Receiver Diagnostics** (`ReceiverDiagnosticsScreen`) — DOP/TTFF/时钟/能力/导航电文/天线信息，RINEX 导出
- **History** (`HistoryScreen`) — 浏览保存的卫星数据快照，趋势与 CSV 导出
- **NMEA** (`NmeaScreen`) — NMEA 监听、解析与导出
- **Navigation Messages** (`NavigationMessageScreen`) — 导航电文监视
- **A-GPS** (`AGpsManagerScreen`) — 下载、导入、注入、自动更新配置
- **Help** (`HelpScreen`) — 使用帮助
- **Settings** (`SettingsScreen`) — 深色模式、NMEA、快照策略

## 关键目录

```
app/src/main/java/com/example/gpstest/
├── AppDependencies.kt            # 组合根：集中惰性创建全部依赖
├── GpsTestApplication.kt         # Application，持有 AppDependencies
├── MainActivity.kt               # 唯一 Activity，Compose 入口，DI 连线，权限，抽屉导航
├── viewmodel/                    # SatelliteViewModel, AGpsViewModel, NavigationMessageViewModel, NmeaViewModel, SettingsViewModel
├── domain/
│   ├── model/                    # 18 个文件：GnssData, GnssSatellite, Constellation, DopInfo, GnssCapabilitiesInfo, AntennaInfo, NavigationMessageFrame, NmeaSentence, PositionSolution, Pseudorange, SatelliteHistory, Settings 等
│   ├── ephemeris/                # GPS LNAV 电文解析/存储、卫星传播、位置观测构建、RINEX 导航解析 (GpsLnavBits, GpsSatellitePropagator, RinexGpsNavigationParser 等)
│   ├── export/                   # RinexWriter (RINEX 3.x 观测/导航文件导出)
│   ├── repository/               # 接口 + 实现配对：GnssRepository, AGpsRepository, SatelliteHistoryRepository
│   └── util/                     # DopCalculator (4×4 Gauss-Jordan), PositionSolver, PseudorangeCalculator, NmeaParser, HistoryCsvExporter, SatelliteListQuery
├── data/
│   ├── source/                   # GnssPlatformSource/Impl, GnssAcquisitionSession/Impl, GnssEventFusion, AGpsDataSource/Impl, AGpsDownloader, DumpsysParser, ShizukuHelper
│   ├── local/                    # RoomSatelliteHistoryStore, SatelliteHistoryDataStore (遗留), SatelliteHistoryPersistence, SettingsStore, AGpsSettingsStore, ExternalGpsEphemerisStore, RinexSessionRecorder, 导出 Helper
│   └── validator/                # XtraDataValidator
├── service/                      # AGpsUpdateWorker (WorkManager CoroutineWorker)
└── ui/
    ├── screens/                  # overview/, satellite/, skychart/, positioning/, diagnostics/, history/, nmea/, navigation/, agps/, help/, settings/
    ├── components/               # 25 个可组合组件 (SatelliteCard, SignalChart, LocationCard, DopCard, SkyChartView 等)
    └── theme/                    # Color.kt, Type.kt, Theme.kt
```

## 开发命令

```bash
# 构建
./gradlew assembleDebug          # Debug APK
./gradlew assembleRelease        # Release APK (R8 已启用；签名配置待发布前补充)

# 测试
./gradlew test                   # 单元测试 (46 个文件 / 约 420 个用例，覆盖 domain/data/viewmodel/ui 状态)
./gradlew testDebugUnitTest      # 显式 debug 单元测试

# 代码检查
./gradlew ktlintCheck            # 运行 ktlint (1.5.0, android 模式)

# 安装
./gradlew installDebug           # 安装 debug APK 到设备

# 清理
./gradlew clean                  # 清理构建产物
```

**JDK 路径**: `C:\Program Files\Java\jdk-21` — 构建前需设置 `JAVA_HOME`：
```bash
export JAVA_HOME="/c/Program Files/Java/jdk-21"
```

**Android SDK 路径**: `D:\android_sdk` — ADB 等工具路径：
```bash
export PATH="$PATH:/d/android_sdk/platform-tools"
```

**CI** (`.github/workflows/ci.yml`): push/PR 到 `master` 时触发 — JDK 21，`./gradlew test`、`assembleDebug`、`assembleRelease`，上传 APK 和测试结果。

## 关键技术细节

- **Compose + Material3** 用于所有 UI；无 XML 布局
- **信号历史追踪**: 每颗卫星维护 60 秒的 `SignalHistory` 环形缓冲区
- **自动快照**: `SatelliteViewModel` 定时触发（间隔/上限/保留天数可在设置中配置），非 WorkManager
- **A-GPS 流程**: 下载 → 验证 → 通过 `LocationManager.sendExtraCommand("delete_aiding_data" / "force_time_injection")` 注入
- **持久化**: Room (历史快照主存储，KSP) + DataStore (设置)；kotlinx-serialization JSON (遗留历史编解码、RINEX/电文等)
- **权限**: `ACCESS_FINE_LOCATION`、`ACCESS_COARSE_LOCATION`、`ACCESS_LOCATION_EXTRA_COMMANDS`、`INTERNET`
- **Release**: R8 (`isMinifyEnabled = true`) + 资源收缩已启用，`proguard-rules.pro` 保留 GNSS 反射 API；签名配置未设置
- **Java 17** 目标；compileSdk/targetSdk 35；minSdk 24

## 代码规范与常用模式

### 命名
- **文件/类**: PascalCase。接口无后缀 (`GnssPlatformSource`)，实现类加 `Impl` 后缀 (`GnssPlatformSourceImpl`)
- **方法**: camelCase，动词开头 (`startListening()`, `downloadAndInject()`, `maybeSaveSnapshot()`)
- **变量**: camelCase。私有后备字段加 `_` 前缀 (`_uiState`, `_ttffState`)。常量使用 `SCREAMING_SNAKE_CASE`
- **Composable 函数**: PascalCase (`SatelliteCard`, `DopCard`)。状态通过 `remember { mutableStateOf() }`
- **密封接口**: `SatelliteUiState`、`AGpsUiState`、`TtffState` 使用嵌套 data class/object 变体

### 架构模式
- **接口 + 实现** 贯穿全项目：所有 DataSource、Repository、Downloader、Store、FileHandler 均遵循此模式
- **callbackFlow** 将 Android 平台回调转换为 Kotlin Flow；会话层用 `shareIn` 多播，单一消费者与多消费者共用同一数据流
- **viewModelScope.launch** 用于所有 ViewModel 异步工作 (在 `onCleared()` 中自动取消)
- **Dispatchers.IO** 用于文件 I/O 和网络操作
- **60 秒环形缓冲区** 每颗卫星的信号历史 (`Map<String, List<SignalReading>>`)

### 通用约定
- Repository 模式：接口在 `domain/repository/`，实现在同包中
- Compose 组件无状态；状态提升至屏幕级可组合组件或 ViewModel
- 所有异步工作使用协程；无 RxJava
- 颜色和主题集中在 `ui/theme/`
- 领域层尽量保持纯 Kotlin（无 `android.*` 依赖），便于 JVM 单测

### 语言
- 注释和文档：中英混合。领域知识、架构决策和面向用户的文档使用中文
- 面向用户的字符串：通过 Android 字符串资源使用中文（`values/` 与 `values-en/` 需同步）

## 重要文件

| 文件 | 用途 |
|------|------|
| `app/src/main/java/com/example/gpstest/MainActivity.kt` | 入口点，抽屉导航宿主，DI 连线，权限处理 |
| `app/src/main/java/com/example/gpstest/AppDependencies.kt` | 组合根 — 集中惰性创建全部依赖与工厂函数 |
| `app/src/main/java/com/example/gpstest/viewmodel/SatelliteViewModel.kt` | GNSS 数据采集，信号历史，TTFF，自动快照，DOP，能力查询 |
| `app/src/main/java/com/example/gpstest/viewmodel/AGpsViewModel.kt` | A-GPS 下载/注入生命周期，WorkManager 调度 |
| `app/src/main/java/com/example/gpstest/data/source/GnssPlatformSourceImpl.kt` | 平台传感器融合 — 将 4 个 Android 回调合并为单个 Flow |
| `app/src/main/java/com/example/gpstest/data/source/GnssAcquisitionSession.kt` | 会话层 — `shareIn` 多播 GNSS/NMEA/电文/天线数据流，Result 包装 |
| `app/src/main/java/com/example/gpstest/domain/util/DopCalculator.kt` | DOP 矩阵运算 (PDOP/HDOP/VDOP/TDOP/GDOP) |
| `app/src/main/java/com/example/gpstest/domain/util/PositionSolver.kt` | GPS L1 C/A 本地定位求解器 |
| `app/src/main/java/com/example/gpstest/domain/export/RinexWriter.kt` | RINEX 3.x 观测/导航文件导出 |
| `app/src/main/java/com/example/gpstest/domain/repository/AGpsRepositoryImpl.kt` | A-GPS 编排器，多 URL 回退和时间衰减状态 |
| `app/src/main/java/com/example/gpstest/data/local/SatelliteHistoryPersistence.kt` | 历史持久化门面 — Room 主存储 + 遗留 DataStore 一次性迁移 + 保留策略 |
| `app/build.gradle.kts` | 应用模块构建配置，所有依赖 |
| `app/proguard-rules.pro` | 保留 GNSS 反射 API |

## 运行时/工具配置

- **JDK**: 17 (源码/目标兼容性)。本地和 CI 使用 JDK 21 作为构建 JDK
- **Gradle**: 8.9，启用配置缓存、并行构建、构建缓存
- **Kotlin 代码风格**: `official`
- **代码检查**: ktlint 1.5.0，通过 `org.jlleitschuh.gradle.ktlint` 插件 (12.1.2)，android 模式
- **Gradle 属性**: `org.gradle.java.home=C:/Program Files/Java/jdk-21` (仅本地；CI 通过 `sed` 移除)
- **无 product flavors** — 仅 `debug` 和 `release` 构建类型
- **Release**: R8 + 资源收缩已启用；签名配置待发布前补充

## 测试与质量保证

**框架**: JUnit 4、MockK、Turbine、kotlinx-coroutines-test、OkHttp MockWebServer。无 Robolectric。单测配置 `isReturnDefaultValues = true`（未 mock 的 `android.util.Log` 等桩方法返回默认值）。

**规模**: 46 个测试文件 / 约 420 个用例，覆盖领域层、数据层、ViewModel 与部分 UI 状态逻辑：

- `data/` (12 个文件): `SatelliteHistoryPersistenceTest`（Room 迁移）、`GnssAcquisitionSessionTest`、`GnssEventFusionTest`、`GnssListenerCleanupTest`、`AGpsDownloaderImplTest` / `AGpsDownloaderDownloadTest`（MockWebServer）、`XtraDataValidatorTest`、`DumpsysParserTest`、`ExternalGpsEphemerisStoreTest`、`RinexSessionRecorderTest`、`AGpsInjectionHistoryCodecTest`、`HistorySnapshotEntityTest`
- `domain/` (25 个文件): 模型 (12)、ephemeris (5)、util (6，含 `DopCalculatorTest`、`PositionSolverTest`、`PseudorangeCalculatorTest`、`NmeaParserTest`、`HistoryCsvExporterTest`、`SatelliteListQueryTest`)、`RinexWriterTest`、`AGpsRepositoryImplTest`
- `viewmodel/` (3 个文件): `SatelliteViewModelTest`、`AGpsViewModelTest`、`NavigationMessageViewModelTest`（MockK + Turbine）
- `ui/` (5 个文件): `SkyChartMathTest`、`SkyChartTransformStateTest`、`FixStatusSummaryStateTest`、`ReceiverDiagnosticsStateTest`、`HelpGuideTest`
- 其他: `AppDependenciesTest`

**测试约定**:
- 文件命名: `<源类名>Test.kt` — 与源文件 1:1 对应
- 包镜像: 测试包与源码包完全一致
- 方法命名: 反引号描述性名称 — `` `quality is EXCELLENT when pdop less than 1` ``
- 测试风格: 直接实例化 data class，断言计算属性；ViewModel/数据源用 MockK 与虚拟协程调度器。无测试基类
- 测试数据: 每个测试类的私有 `makeSatellite()` 等辅助函数

**未测试**: Compose UI 渲染/交互（有 androidTest 依赖但未写用例）、`AGpsUpdateWorker`（依赖注入不可测，见 TODO.md P2）、`GnssPlatformSourceImpl`（平台绑定，需薄适配层或 Robolectric）。
