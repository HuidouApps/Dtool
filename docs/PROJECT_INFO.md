# Dtool 项目说明

## 项目概述

Dtool（`dev.huidou.dbtool`）是一个基于 Android + Kotlin + Jetpack Compose 的数据库管理工具：可浏览和管理应用目录下的 SQLite 数据库（库 / 表 / 数据增删改查），同时使用 Room 管理应用自身的用户数据。原独立应用 aqq（`dev.huidou.db`）已并入 app，其完整浏览页作为侧栏 **DataBase** 入口保留。

## 模块结构

### 1. app 模块（主应用）

- **类型**: Android Application
- **包名**: `dev.huidou.dbtool`
- **版本**: versionCode = `baseVersionCode` 260000 + git 提交数，versionName = `baseVersionName` `26.12.06` + `-<7 位 git hash>`（常量在 `app/build.gradle.kts` 顶部计算）
- **SDK**: compileSdk 37.2 / minSdk 29 / targetSdk 36，Java 21
- **ABI**: `arm64-v8a`、`x86_64`
- **UI 结构**（Material3 + Compose，单 Activity）:
  - `ui/DatabaseManagementScreen.kt` — 侧栏导航容器：ModalNavigationDrawer + AnimatedContent 前进/后退过渡动画 + BackHandler
  - `ui/database/DatabaseListScreen.kt` — 数据库列表（创建 / 重命名 / 删除 / 批量操作 / 总大小）
  - `ui/database/TableListScreen.kt` — 表列表（创建 / 删除 / 结构查看）
  - `ui/database/DataBrowserScreen.kt` — 数据浏览与编辑（分页 / 插入 / 更新 / 删除）
  - `ui/UserManagementScreen.kt` — Room 用户数据管理
  - `ui/SettingsScreen.kt`、`ui/AboutScreen.kt`、`ui/AboutAppScreen.kt`、`ui/OpenSourceLicensesScreen.kt`
  - `components/DataTable.kt` — 通用表格组件
- **侧栏入口**: 数据库管理（默认）、DataBase、设置、开发者页、关于应用；设置页可进入开源许可
- **db 包**（合并自 aqq，保留原包名 `dev.huidou.db.*`）:
  - `db/ui/DatabaseBrowserScreen.kt` — DataBase 页：左库右表；左上角按钮单击呼出侧栏、长按刷新数据库列表
  - `db/service/DatabaseService.kt` — AIDL 服务实现（库 / 表 / 数据 CRUD，JSON 序列化结果）
  - `db/provider/DatabaseContentProvider.kt` — users 表 ContentProvider
  - `db/provider/UniversalDatabaseProvider.kt` — 通用库 / 表 / 数据 ContentProvider
- **通信客户端**:
  - `service/DatabaseServiceClient.kt` — 通过显式 ComponentName 绑定本应用 DatabaseService
  - `provider/DatabaseClient.kt`、`provider/UniversalDatabaseClient.kt` — ContentProvider 客户端

### 2. database 模块（共享数据库库）

- **类型**: Android Library
- **namespace**: `dev.huidou.database`（源码包名 `dev.huidou.db`）
- **包含**:
  - `User` 实体、`UserDao`
  - `AppDatabase`（数据库名 `app_database`，Room + KSP）
  - `DatabaseRepository`

### 3. aqq 模块（已移除）

- 原独立应用（`dev.huidou.db`）的全部功能已合并进 app 的 `dev.huidou.db.*` 包
- `settings.gradle.kts` 仅注册 `:app` 与 `:database`，aqq 模块及其源码目录已不存在

## 数据库技术

| 层 | 技术 | 用途 |
|---|---|---|
| 应用自身数据 | Room 2.8.5 + KSP（framework SQLite） | `app_database` 库中的 users 表（User / UserDao / DatabaseRepository） |
| 数据库管理工具 | bundled SQLite（`androidx.sqlite:sqlite-bundled` 2.6.2） | 固定 SQLite 引擎版本，直接操作 `/data/data/dev.huidou.dbtool/databases/` 下的库文件 |
| 跨组件通道 | AIDL + ContentProvider | UI 与数据库操作解耦 |
| 偏好设置 | DataStore Preferences | 主题模式 / 动态取色等（非 SQLite） |

**SQLite 引擎说明**

- 数据库管理工具（`DatabaseService` / `UniversalDatabaseProvider`）通过 `androidx.sqlite:sqlite-bundled` 使用打包进 APK 的 SQLite，引擎版本固定，不受设备系统 SQLite 版本（Android 10 仅 3.28）影响，旧设备也能打开使用 JSON、FTS5、STRICT 表等新特性的数据库
- 应用自身的 Room 数据库仍使用 framework SQLite，两者互不影响
- native 库（`libsqliteJni.so`，约 1 MB/ABI）按 `arm64-v8a`、`x86_64` 两个 ABI 打包
- 访问辅助类：`db/util/BundledSqlite.kt`（连接管理、标识符引用、类型读写）

**数据库文件约定**

- 应用内创建数据库统一使用 `.sqlite` 后缀：输入 `mydb` → `mydb.sqlite`；误写 `mydb.db` → 自动纠正为 `mydb.sqlite`
- 列表识别 `.sqlite` / `.db` / `.sqlite3` / `.db3`（由 `db/util/DatabaseFiles.kt` 统一判断），排除 `-journal` / `-wal` / `-shm` 附属文件，MT 文件提供器等外部导入的 `.db` 文件可直接显示
- 批量重命名要求以 `.sqlite` 或 `.db` 结尾
- 手动导入数据库文件（`dbtool/service/DatabaseFileImporter.kt`，数据库列表页菜单 / 空状态按钮）：通过系统文件选择器多选，校验 SQLite 文件头（`SQLite format 3\0`），按主库名自动归组选中的或同目录探测到的 `-journal` / `-wal` / `-shm` 附属文件；先在临时目录落盘并用 bundled SQLite 打开验证（触发热日志 / WAL 恢复）后替换目标，同名冲突需确认覆盖

**大表读取保护**

- 数据浏览页按页读取（每页 100 行）：AIDL 末尾追加 `countRows` / `queryDataPaged`（保持旧方法 transaction code 兼容），`DatabaseAccess.queryDataPaged` 返回 `PagedData(rows, total)`；旧版数据源无分页接口时由客户端对全量结果切片
- 不分页的旧 `queryData` 最多返回 1000 行；单单元格文本超过 2048 字符截断为 `…（共 N 字符）`，BLOB 显示为 `<BLOB N 字节>`（`BundledSqlite.safeCellValue`）
- `components/DataTable.kt` 使用 `LazyColumn` 懒加载只渲染可见行，列宽估算只参考前 40 个字符；数据浏览的数据库调用在 IO 线程执行；编辑数据只提交改动过的列，避免截断值 / BLOB 摘要写回数据库

**组件注册**（app/AndroidManifest.xml）

| 组件 | 名称 | 说明 |
|---|---|---|
| Service | `dev.huidou.db.service.DatabaseService` | action `dev.huidou.dbtool.action.BIND_DATABASE_SERVICE` |
| Provider | `dev.huidou.db.provider.DatabaseContentProvider` | authority `dev.huidou.dbtool.provider`（users） |
| Provider | `dev.huidou.db.provider.UniversalDatabaseProvider` | authority `dev.huidou.dbtool.universal`（通用库 / 表 / 数据） |

AIDL 接口定义：`app/src/main/aidl/dev/huidou/db/aidl/IDatabaseService.aidl`

## 技术栈

| 类别 | 内容 |
|---|---|
| 语言 | Kotlin 2.5.0 |
| UI | Jetpack Compose（BOM 2026.12.00）+ Material3 + material-icons-extended |
| 数据库 | Room 2.8.5（framework SQLite）+ androidx.sqlite:sqlite-bundled 2.6.2（工具侧）、AIDL、ContentProvider |
| 异步 | Kotlin Coroutines + Flow |
| 依赖注入 | 手动依赖管理 |
| 构建 | Gradle Kotlin DSL + Version Catalog，AGP 9.5.2，KSP 2.3.15，NDK 30.0.14904198，buildTools 37.0.0 |
| 签名 | 可选参数 `SecKeyFile` / `SecKeyPasswd` / `SecAlias` / `SecPassword`，缺省使用 debug 签名 |
| 国际化 | 22 个 strings.xml（默认中文 + 21 个语言区域），APK 不拆语言包 |

## 主要功能

1. 数据库管理：创建 / 重命名 / 删除 / 批量操作 / 容量统计 / 手动导入 SQLite 文件（含附属文件）
2. 表管理：创建 / 删除 / 结构查看
3. 数据浏览与编辑：分页、插入、更新、删除
4. DataBase 浏览页：左库右表快速浏览，侧栏按钮长按刷新
5. 用户数据管理：Room + ContentProvider
6. 主题：浅色 / 深色 / 跟随系统 + Android 12+ 动态取色

## 数据表结构

**users 表**（Room，`app_database`）

- id: Int（主键，自增）
- name: String（姓名）
- email: String（邮箱）
- age: Int（年龄）
- city: String（城市）

## 构建与运行

```bash
# 构建主应用（debug / release）
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease

# 仅构建 Room 库模块
./gradlew :database:assembleDebug
```

- 运行：Android Studio 运行配置选择 `app`
- CI：`.github/workflows/android.yml`（debug）与 `release.yml`（release）均使用 JDK 21，仅构建 app（含 database 依赖）
- 发布版本号从 `app/build.gradle.kts` 的 `baseVersionName` 常量提取（APK 命名 `DBTool-v<baseVersionName>-U-R.apk`）

## 架构说明

```
MainActivity（主题 + ThemeViewModel）
└── DatabaseManagementScreen（侧栏 + AnimatedContent 路由 + BackHandler）
    ├── DatabaseList → TableList → DataBrowser
    │      └── DatabaseServiceClient ──AIDL──> DatabaseService ──> bundled SQLite (SQLite 数据库文件)
    ├── DataBaseBrowser（左库右表，直读 databases 目录 + AIDL）
    ├── 用户数据 ──> ContentProvider（DatabaseClient / UniversalDatabaseClient）
    │      └── DatabaseContentProvider / UniversalDatabaseProvider ──> Room（database 模块）
    ├── Settings（DataStore 偏好 + ThemeViewModel）
    └── AboutApp / About / OpenSourceLicenses
```

app 是唯一应用模块，database 为共享库模块（Room）。
