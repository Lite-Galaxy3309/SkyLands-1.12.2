# SkyLands(1.12.2)

睡觉时有概率把你送进某个"梦境世界",死在那边或者掉出虚空就送回主世界。
地形全部由 **173generator**(`DreamGenerator-1.12.2.jar` 的插件名)生成。

> **重要:插件名不一样。** 1.20.1 上生成器插件叫 `OldGenerator`,
> 1.12.2 上叫 `173generator` —— 本模块的 `softdepend` 和内部查找都是按 `173generator` 写的。
> 不要混装 1.20.1 的 jar。
>
> 月球不在这里(1.12.2 版从来没有月球生成器)。1.20.1 的月球由
> [MoonDream](https://github.com/Lite-Galaxy3309/MoonDream-1.20.1) 管理。

---

## 依赖

| 插件 | 必需 | 说明 |
|---|---|---|
| **173generator**(`DreamGenerator-1.12.2.jar`) | 必需 | 提供 `sb173` / `b173` / `alpha` / `alpha_winter` / `infdev` / `hell` |
| ProtocolLib | 否 | 173generator 的 `softdepend` |

运行环境:Spigot/Paper **1.12.2** + Java 8(`pom.xml` 依赖 `bukkit:1.12.2-R0.1-SNAPSHOT`)。

---

## 快速开始

1. 把 `SkyLands-1.12.2.jar` 和 `DreamGenerator-1.12.2.jar` 放进 `plugins/`
2. 启动一次,生成 `plugins/SkyLands/config.yml`
3. 改 `worlds` 段(默认配了 6 个世界),重启
4. `/skylands status` 确认梦境世界都建好了

---

## 配置

### 全局

| 键 | 默认 | 说明 |
|---|---|---|
| `enabled` | `true` | 总开关 |
| `chance` | `15` | 睡觉被送走的总概率(0~100,支持小数) |
| `disable-mob-spawning` | `true` | 梦境世界禁止刷怪 |
| `sleep.require-overworld` | `true` | 只有主世界睡觉才算数 |
| `sleep.skip-if-in-dream` | `true` | 已经在梦境里的玩家不重复送 |

> `chance` 是"被送走"的**总**概率,命中后在所有梦境世界里**等概率随机**挑一个。

### `worlds` 每个世界

| 键 | 默认 | 说明 |
|---|---|---|
| `generator-id` | — | 交给 173generator:`sb173` / `b173` / `alpha` / `alpha_winter` / `infdev` / `hell` |
| `environment` | `NORMAL` | `NORMAL` 或 `NETHER`(**不支持 `THE_END`**) |
| `spawn-y` | `0` | 出生平台高度;`0` = 自动取原点最高方块 |
| `fallback-y` | `100` | 自动探测失败时用这个高度铺平台 |
| `spawn-platform-radius` | `3` | 出生平台半径(方块),`0` = 不铺 |
| `void-y` | `0` | 掉到这个 Y 以下就送回主世界 |
| `winter-mode` | `false` | 仅 `winter` 世界用:常驻降雪 + 补雪 / 结冰 |

---

## 默认世界

| key | generator-id | 是什么 |
|---|---|---|
| `skylands` | `sb173` | Beta 1.7.3 天域(浮空岛) |
| `alpha` | `alpha` | Alpha 1.2.3_02 主世界(173generator 内部按 `b173` 处理) |
| `beta` | `b173` | Beta 1.7.3 主世界 |
| `infdev` | `infdev` | InfDev 20100227 高度图地形(海洋多、有砖块金字塔、没有基岩) |
| `winter` | `alpha_winter` | Alpha 1.1.x 雪世界(地形同 b173,群系强制雪原/雪林、雪层铺满) |
| `alphanether` | `b173` + `environment: NETHER` | Alpha 1.2.3_02 下界(`hell` 与 `nether` 等价) |

细节:

- 只要世界的 `environment` 是 `NETHER`,173generator 就会用下界生成器,
  `generator-id` 此时被环境覆盖 —— 和 1.20.1 版一致
- `hell` 和 `nether` 在 173generator 里是同一个东西(别名)
- **1.12.2 没有 `World#getMinHeight()`**:世界纵向只有 **0..127**,
  所以自动探测的下界是 0,`void-y` 用 0 就够

---

## 指令

| 指令 | 权限 | 说明 |
|---|---|---|
| `/skylands status` | `skylands.use` | 查看总开关、概率、世界列表 |
| `/skylands on` / `off` | `skylands.admin` | 总开关 |
| `/skylands chance <0-100>` | `skylands.admin` | 改睡觉概率 |
| `/skylands warp [玩家] [世界]` | `skylands.admin` | 送进梦境(不给世界名就随机) |
| `/skylands leave [玩家]` | `skylands.admin` | 送回主世界 |
| `/skylands reload` | `skylands.admin` | 重载配置 |

别名:`/sky`、`/tianyu`。

## 权限

| 权限 | 默认 | 说明 |
|---|---|---|
| `skylands.use` | `true` | 允许睡觉时被送进梦境 |
| `skylands.admin` | `op` | 开关 / 概率 / 传送他人 / 重载 |

---

## 行为细节

- 睡觉只判定一次,命中后等概率随机选世界
- 死在梦境 / `y < void-y` → 回主世界重生点
- 出生平台:`spawn-platform-radius` 半径方台;`spawn-y: 0` 自动找最高方块,失败用 `fallback-y`
  (会先强制生成原点区块,否则 `getHighestBlockYAt` 读到的是空的)
- 冬季模式:常驻降雪 + 每秒"64 区块 × 每区块 2 列"套 Alpha 1.0.4 的规则补雪 / 水面结冰

---

## 与 1.20.1 版的差异

| 项 | 1.12.2(本模块) | 1.20.1 |
|---|---|---|
| 生成器插件名 | **`173generator`** | `OldGenerator` |
| 依赖的 API | `bukkit:1.12.2` | `paper-api:1.20.1` |
| 世界高度 | 0..127 | -64..319 |
| `getMinHeight()` | 不存在(下界 0) | 可用 |
| 插件名冲突 | 与 1.20.1 版互斥 | 与 1.12.2 版互斥 |

---

## 构建

```bash
# 工作区根目录
scripts/build-skylands-1.12.2.cmd
```

产物:`target/SkyLands-1.12.2.jar`
(Maven 本地仓库 `.m2repo`)
