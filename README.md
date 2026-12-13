# Dtool
[![AI Assisted](https://img.shields.io/badge/AI-Assisted-blue.svg)](https://github.com/HuidouApps)<br>


## 一个自制本地存储数据库小工具

## 项目结构

### app 模块

```text
app/
├── build.gradle.kts                          # 模块构建脚本（Compose、AIDL、Room、bundled SQLite）
├── proguard-rules.pro                        # 混淆规则
└── src/main/
    ├── AndroidManifest.xml                   # 入口 Activity、ContentProvider / Service 注册、语言与备份配置
    ├── aidl/
    │   └── dev/huidou/db/aidl/
    │       └── IDatabaseService.aidl          # AIDL 接口：数据库 / 表 / 数据的 CRUD 声明
    ├── java/dev/huidou/
    │   ├── db/                                # 数据层：AIDL 服务端 + ContentProvider + bundled SQLite
    │   │   ├── provider/
    │   │   │   ├── DatabaseContentProvider.kt # users 表的 ContentProvider（authority: dev.huidou.dbtool.provider）
    │   │   │   └── UniversalDatabaseProvider.kt # 通用数据库管理 ContentProvider（authority: dev.huidou.dbtool.universal）
    │   │   ├── service/
    │   │   │   └── DatabaseService.kt          # AIDL 服务实现，统一以 bundled SQLite 执行 SQL
    │   │   ├── ui/
    │   │   │   └── DatabaseBrowserScreen.kt    # DataBase 浏览页：左侧库列表 + 右侧表列表（只读）
    │   │   └── util/
    │   │       └── BundledSqlite.kt            # bundled SQLite 连接 / 执行 / 绑定取值辅助
    │   └── dbtool/                            # 表现层：Compose UI、客户端封装、主题
    │       ├── MainActivity.kt                # 应用唯一 Activity，装配主题并承载主界面
    │       ├── components/
    │       │   └── DataTable.kt                # 通用数据表格组件（表头 / 行 / 长按回调）
    │       ├── provider/
    │       │   ├── DatabaseClient.kt           # 经 ContentProvider 访问 users 表
    │       │   └── UniversalDatabaseClient.kt  # 经 AIDL 访问通用数据库管理能力
    │       ├── service/
    │       │   └── DatabaseServiceClient.kt    # DatabaseService 的绑定与 AIDL 调用封装
    │       └── ui/
    │           ├── AboutAppScreen.kt           # 关于应用：头像、贡献者、技术徽标
    │           ├── AboutScreen.kt              # 开发者页：三段文字 + GitHub 入口
    │           ├── DatabaseManagementScreen.kt # 主界面：侧边栏导航 + 页面切换动画 + 返回键处理
    │           ├── OpenSourceLicensesScreen.kt # 开源许可列表
    │           ├── SettingsScreen.kt           # 设置页：语言、主题、存储统计、开源许可入口
    │           ├── UserManagementScreen.kt     # 用户表示例页（ContentProvider CRUD 演示）
    │           ├── database/
    │           │   ├── DatabaseListScreen.kt   # 数据库列表页：创建 / 删除 / 批量管理
    │           │   ├── DataBrowserScreen.kt    # 数据浏览页：记录 CRUD，自动识别主键与自增列
    │           │   └── TableListScreen.kt      # 数据表列表页：创建 / 删除表
    │           └── theme/
    │               ├── Color.kt                # 品牌配色（蓝色系）
    │               ├── Theme.kt                # DtoolTheme：动态取色、状态栏适配
    │               ├── ThemeViewModel.kt       # 主题模式与动态取色持久化（DataStore）
    │               └── Type.kt                 # Material 3 字体排版
    └── res/
        ├── drawable/                           # 22 个矢量图标（UI 图标、品牌图标、启动图标前景）
        ├── mipmap-anydpi/                      # 自适应启动图标（ic_launcher / ic_launcher_round）
        ├── mipmap-xxxhdpi/                     # 开发者头像 dev_huidou.jpg
        ├── values/
        │   ├── colors.xml                      # 颜色定义
        │   ├── strings.xml                     # 默认文案（简体中文）
        │   └── themes.xml                      # 应用主题 Theme.Dtool
        ├── values-night/
        │   └── color.xml                       # 深色模式颜色（light_and_night）
        ├── values-ar-rSA/ … values-zh-rTW/     # 21 套语言翻译（各含 strings.xml 见下表）
        └── xml/
            ├── backup_rules.xml                # 备份规则
            ├── data_extraction_rules.xml       # 数据迁移规则
            └── locales_config.xml              # 系统级语言列表配置
```

### 多语言资源目录

| 目录 | 语言 | 目录 | 语言 |
| --- | --- | --- | --- |
| `values/` | 默认（简体中文） | `values-ja-rJP/` | 日语 |
| `values-ar-rSA/` | 阿拉伯语 | `values-ko-rKR/` | 韩语 |
| `values-bn-rBD/` | 孟加拉语 | `values-pt-rBR/` | 葡萄牙语（巴西） |
| `values-de-rDE/` | 德语 | `values-ru-rRU/` | 俄语 |
| `values-el-rGR/` | 希腊语 | `values-th-rTH/` | 泰语 |
| `values-en-rGB/` | 英语（英国） | `values-tr-rTR/` | 土耳其语 |
| `values-en-rUS/` | 英语（美国） | `values-vi-rVN/` | 越南语 |
| `values-es-rES/` | 西班牙语 | `values-zh-rCN/` | 简体中文 |
| `values-fr-rFR/` | 法语 | `values-zh-rHK/` | 繁体中文（香港） |
| `values-hi-rIN/` | 印地语 | `values-zh-rTW/` | 繁体中文（台湾） |
| `values-in-rID/` | 印度尼西亚语 | `values-it-rIT/` | 意大利语 |

### 运行时调用链

```text
Compose UI（dbtool/ui、db/ui）
    ├─ DatabaseServiceClient ──AIDL──> DatabaseService ─┐
    ├─ UniversalDatabaseClient ────────────────┘        ├─> BundledSqlite ─> *.sqlite
    └─ DatabaseClient ──ContentResolver──> DatabaseContentProvider / UniversalDatabaseProvider
```

- 所有 SQL 统一走 `androidx.sqlite:sqlite-bundled`，数据库文件统一为 `.sqlite` 后缀，SQL 能力不随系统版本变化。
- 应用自身的 Room 数据库使用 framework SQLite，与管理工具访问的数据库互不影响。
- 界面导航集中在 `DatabaseManagementScreen` 的 `DatabaseNavigation` 密封类中，返回键行为在同一个 `BackHandler` 里统一收敛。