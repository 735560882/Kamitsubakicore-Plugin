# P0 任务拆解

本文档列出 KamitsubakiCore 第一阶段（P0）的全部任务，包括输入、输出、验收标准和依赖关系。

P0 包括四组：

- P0-1 数据库基础设施
- P0-2 玩家数据管理
- P0-3 侵蚀度计算
- P0-4 fG 经济

## 说明

- 玩家注册、登录与密码校验由 **AuthMe** 插件独立负责。Core 不读写 AuthMe 的密码数据，仅通过 UUID 关联游戏数据。
- 所有任务的参数以 `README.md` 中“已确认的 V1 规则”为准。

---

## P0-1 数据库基础设施

### 任务 1.1：SQLite 连接池与初始化

- **输入**：无
- **输出**：`DatabaseManager` 类，负责打开和关闭 SQLite 连接，支持连接池（HikariCP 或 SQLite 内置），仅初始化迁移版本表 schema_version（若不存在）；业务表由任务 1.2 创建
- **验收**：插件启动时日志输出“数据库已连接”；`/kamitsubaki db status` 返回连接状态和表数量
- **依赖**：无

### 任务 1.2：表结构定义与迁移机制

- **输入**：`README.md` 中已确认的规则参数（侵蚀度阈值、事件延迟等）
- **输出**：
  - `src/main/resources/db/migration/` 中按版本编号的 SQL 脚本，包含以下表：
    - `players`：UUID、组别、存在值、fG 余额（`fg_balance`，`INTEGER NOT NULL DEFAULT 0`）、最后登录时间
    - `blocks`：街区 ID、侵蚀度、复兴基金、最后更新时间
    - `fg_transactions`：交易 ID、发起者、接收者、金额、抽成、时间戳
    - `event_log`：事件 ID、街区、类型、结果、时间戳
  - `MigrationManager`，支持版本号递增
- **验收**：首次启动自动建表；`/kamitsubaki db migrate` 可手动触发迁移；版本号记录在 `schema_version` 表中
- **依赖**：1.1

### 任务 1.3：基础 DAO

- **输入**：1.2 的表结构
- **输出**：`PlayerDao`、`BlockDao`、`FgTransactionDao`、`EventLogDao`。每个 DAO 提供 insert、update、query、delete 基础方法，不包含业务逻辑
- **验收**：单元测试覆盖每个 DAO 的 CRUD 操作，测试通过
- **依赖**：1.2

---

## P0-2 玩家数据管理

### 任务 2.1：玩家进服与离线数据加载、保存

- **输入**：`PlayerDao`
- **输出**：`PlayerDataManager`。监听 `PlayerJoinEvent` 从数据库加载玩家数据到内存缓存（`Map<UUID, PlayerData>`）；监听 `PlayerQuitEvent` 将内存数据写回数据库
- **验收**：玩家进服后 `/kamitsubaki player info` 显示其组别、存在值、fG 余额；离线后重新进服，数据不丢失
- **依赖**：1.3

### 任务 2.2：玩家组别（盟约）绑定

- **输入**：`PlayerDataManager`
- **输出**：`/kamitsubaki covenant set <组别>` 指令（仅管理员可用），将玩家绑定到可、裏、羽、星、狐五组之一，写入 `players.covenant` 字段。未绑定时默认为 `unset`
- **工程阶段临时命名**：在正式完工前，组别统一使用 A、B、C、D、E 作为临时命名，正式完工后替换为可、裏、羽、星、狐。
- **验收**：绑定后 `/kamitsubaki player info` 显示组别；重复绑定会覆盖旧值，并记录日志
- **依赖**：2.1

### 任务 2.3：存在值基础读写

- **输入**：`PlayerDataManager`
- **输出**：`ExistenceManager`，提供 `getExistence(UUID)`、`setExistence(UUID, int)`、`consumeExistence(UUID, int)` 方法。存在值范围为 0–100，归零时触发 `ExistenceDepletedEvent`（自定义事件，暂不处理具体后果）
- **验收**：`/kamitsubaki existence get` 和 `set` 可读写；消耗到 0 时日志输出“存在值归零”并触发事件
- **依赖**：2.1

---

## P0-3 侵蚀度计算

### 任务 3.1：街区定义与基础配置

- **输入**：WorldGuard 已划定的街区区域（零番街至少一个区域）
- **输出**：`BlockRegistry`，从 `blocks.yml` 读取街区 ID、显示名、对应的 WorldGuard 区域名和基础侵蚀速率；启动时校验 WorldGuard 区域是否存在
- **验收**：`/kamitsubaki block list` 列出已配置街区及其当前侵蚀度；WorldGuard 区域不存在时日志警告并跳过该街区
- **依赖**：1.3

### 任务 3.2：侵蚀度定时增长

- **输入**：`BlockRegistry`、`BlockDao`
- **输出**：`ErosionTicker`，每 N 分钟（可配置，默认 5 分钟）对所有街区执行：侵蚀度 += 基础速率 × 在线人数系数。在线人数系数从 `config.yml` 读取，例如 0 人为 0.5，1–5 人为 1.0，6–10 人为 1.5。结果写回数据库并更新内存缓存
- **验收**：手动调低 tick 间隔后，侵蚀度按预期增长；`/kamitsubaki block info <街区>` 显示当前值和最近一次增长时间
- **依赖**：3.1

### 任务 3.3：侵蚀度阈值事件触发

- **输入**：`ErosionTicker`，以及 `README.md` 中已确认的参数（阈值 80、随机延迟 10–30 分钟、最长等待 24 小时）
- **输出**：`ErosionThresholdMonitor`
  - 街区侵蚀度 ≥ 80 时，将该街区标记为“待触发”并记录时间戳；
  - 在随机延迟后检查在线人数是否满足最低要求（可配置，默认 3 人）；
  - 满足则触发 `EmergencyEventTriggeredEvent`（自定义事件，暂不实现具体副本）；
  - 不满足则进入降级检查，24 小时内仍未满足则取消，并记录到 `event_log`
- **验收**：手动将某街区侵蚀度设为 80，日志在随机延迟后输出“事件待触发→触发/降级/取消”；`/kamitsubaki event status` 显示当前待触发状态
- **依赖**：3.2

### 任务 3.4：侵蚀度下降接口

- **输入**：`BlockDao`
- **输出**：`ErosionManager.reduceErosion(blockId, amount, reason)` 方法，供净化任务或限时副本调用。每次下降都记录到 `event_log`
- **验收**：`/kamitsubaki block reduce <街区> <数值>` 可手动降低侵蚀度，并记录原因
- **依赖**：3.2

---

## P0-4 fG 经济

### 任务 4.1：Vault 经济接口实现

- **输入**：Vault 已安装
- **输出**：`KamitsubakiEconomy` 实现 `net.milkbowl.vault.economy.Economy` 接口。`getBalance`、`depositPlayer`、`withdrawPlayer` 读写 `players.fg_balance` 字段；`hasBankSupport` 返回 `false`；`getBanks` 返回空列表
- **验收**：EssentialsX 的 `/money` 显示玩家 fG 余额；`/eco give <玩家> 100` 后余额增加 100
- **依赖**：2.1

### 任务 4.2：fG 转账与抽成

- **输入**：`KamitsubakiEconomy`、`FgTransactionDao`
- **输出**：`/kamitsubaki fg pay <玩家> <金额>` 指令。发起者扣款，接收者收款，并按配置比例（默认 2%）抽成进入接收者所在街区的复兴基金（`blocks.revival_fund`）。每笔交易写入 `fg_transactions`
- **验收**：A 转给 B 100 fG，A 扣 100，B 收 98，B 所在街区复兴基金增加 2；`/kamitsubaki fg history` 显示最近 10 笔交易
- **依赖**：4.1

### 任务 4.3：复兴基金查询与捐赠

- **输入**：`BlockDao`
- **输出**：
  - `/kamitsubaki revival fund <街区>` 查询当前复兴基金；
  - `/kamitsubaki revival donate <街区> <金额>` 从玩家 fG 扣除，并累加到街区复兴基金，记录到 `event_log`；
  - `/kamitsubaki revival set <街区> <金额>` 直接设置街区复兴基金（仅 OP 可用），记录到 `event_log`，用于测试和管理
  - `/kamitsubaki revival top` 按基金排序显示各街区
- **验收**：捐赠后基金增加，玩家余额减少；排行显示正确
- **依赖**：4.2

### 任务 4.4：复兴基金阈值解锁（占位）

- **输入**：`BlockDao`
- **输出**：配置文件 `revival_milestones.yml`，定义每个街区的基金阈值和对应解锁内容 ID（例如 `zero_district_milestone_1: 5000`）。基金跨过阈值时触发 `RevivalMilestoneReachedEvent`（自定义事件，暂不实现具体解锁逻辑，只记录日志）
- **验收**：手动将基金设为阈值，日志输出“街区 X 达成里程碑 Y”；`/kamitsubaki revival milestones` 列出所有阈值及达成状态
- **依赖**：4.3

---

## 开发顺序与依赖关系

```
P0-1 数据库基础设施
  ├── 1.1 连接池
  ├── 1.2 表结构
  └── 1.3 DAO
        ↓
P0-2 玩家数据
  ├── 2.1 进服/离线加载
  ├── 2.2 组别绑定
  └── 2.3 存在值读写
        ↓
P0-3 侵蚀度
  ├── 3.1 街区配置
  ├── 3.2 定时增长
  ├── 3.3 阈值事件触发
  └── 3.4 下降接口
        ↓
P0-4 fG 经济
  ├── 4.1 Vault 接口
  ├── 4.2 转账与抽成
  ├── 4.3 复兴基金
  └── 4.4 阈值解锁占位
```

### 推荐推进顺序

1.1 → 1.2 → 1.3 → 2.1 → 3.1 → 3.2 → 4.1 → 4.2 → 2.3 → 3.3 → 3.4 → 4.3 → 4.4 → 2.2

先打通四个最小闭环：**数据库能运行、玩家能进服、侵蚀度能增长、fG 能转账**。然后再补充组别绑定和阈值事件。

任务 2.2（组别绑定）放在最后，因为它依赖前面所有模块稳定。第一版测试时，可以先直接在数据库中手动修改组别，不阻塞核心循环的验证。

---

## PR 描述模板

每个任务完成后，PR 描述应包含：

1. 对应 issue 编号（例如 `Closes #12`）
2. 变更范围（只改了什么，没改什么）
3. 测试方式（手动指令、单元测试或日志截图）
4. 已知限制（如有）
