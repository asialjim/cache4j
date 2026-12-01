# 策略

策略决定一个 namespace 的**全部行为参数**：本地怎么存、中央存多久、怎么对账、怎么判热。

---

## 一、为什么有两个形态

| | `CacheStrategyProperty` | `CacheStrategy` |
|---|---|---|
| 形态 | 普通 POJO（36 个字段） | record，字段全是 `Supplier` |
| 能序列化吗 | ✓ | ✗ lambda 的隐藏类名，跨进程还原不回来 |
| 用途 | 持久化（数据库、Redis） | 运行时读取 |

### `CacheStrategy` 为什么用 `Supplier`

策略会被反复读取——每判一次副本新鲜度、每算一次 TTL 都要问。用 `Supplier` 让"读到的永远是当前值"，配置改了立刻生效，不必层层传参。

### 代价是必须有两个形态

`Supplier` 写出去只是一串 `CacheStrategyProperty$$Lambda/0x...`，**带 JVM 启动哈希，重启后无法解析**。

如果把它直接写进中央缓存，会得到：重启后反序列化失败 → failOpen → **整个策略缓存失效** → 每次请求都回源。缓存等于不存在。

所以持久化只能走 `CacheStrategyProperty`，读出来再 `.cacheStrategy()` 转成运行时形态。两个形态并存是这套设计的必然结果，不是冗余。

---

## 二、快照

```java
public CacheStrategy snapshot()
```

把所有 `Supplier` 求值一次，冻结成一份固定值的策略。

### 为什么需要

一次缓存操作往往跨好几跳（本地读、中央读、回填、写版本）。如果中途策略被改，前后几跳用的就是**两套 TTL 与阈值**，事后看日志完全无法解释。

快照把"这次操作认哪份配置"固定下来：操作开始时取一份，全程只用它。这就是那些 `*Snapshot` 参数的由来。

### 实现

先逐字段求值装进 `CacheStrategyProperty`，再 `.cacheStrategy()` 转回来——此时那些 `Supplier` 已经退化成"返回同一个常量"的闭包。借道属性对象是为了复用同一套字段定义，不必维护第二份拷贝逻辑。

### 反向的机制

`CacheStrategyProperty.cacheStrategy()` 传的是**方法引用**（`this::getXxx`），不是值。所以改属性对象的字段，策略读到的值就跟着变——这就是"配置改了立刻生效"的实现方式。

`snapshot()` 和 `cacheStrategy()` 是一对反向操作：

```text
cacheStrategy()  →  创建绑在属性对象上的视图（动态）
snapshot()       →  冻结当前值（静态）
```

---

## 三、两个来源

| 来源 | 内容 | 特点 |
|---|---|---|
| `CacheBlock` 枚举 | namespace、描述、默认本地策略 | 编译期可见，随代码发布 |
| 策略仓库（如数据库表） | 具体调优参数 | 运行期可改，不用发版 |

**叠加使用**：仓库里**有**该 namespace 就用仓库的值，**没有**就回落到枚举的声明值。

所以新增缓存时：先写枚举（保证代码里有声明），再按需往仓库补调优参数。

### `CacheBlock` 为什么强制枚举

`CacheBlockScanner` 只认枚举。这样"这个应用声明了哪些缓存"在编译期就是可穷尽的——IDE 能列全、能跳转。而接口实现类做不到：谁都可以实现一个，无从枚举。

### 拼错 cacheName 会怎样

不会报错。`CacheBlockTranslator.translate(namespace)` 会给一个默认策略：

```java
public CacheStrategyProperty translate(String namespace) {
    return translate(namespace, namespace + "默认策略", LocalStrategy.DYNAMIC.name());
}
```

本地策略固定用 `DYNAMIC` 而不是 `STATIC`：没声明的 namespace 我们不知道它的访问分布，贸然全量缓存本地，遇到大基数的 key 会直接把堆撑爆。

**后果**：缓存照样工作，只是策略不是你声明的那份，而且没有任何提示。

---

## 四、参数表

默认值来自 `CacheBlockTranslator`，每一条都带业务推算。

### 本地

| 参数 | 默认 | 含义与推算 |
|---|---|---|
| `localStrategy` | `DYNAMIC` | 本地策略 |
| `localMaxSize` | 10000 | 条目上限。按 DTO 平均 0.5~1KB 算约 10MB，是"本地缓存值得存在"的最小量级 |
| `localTtl` | 120 秒 | 兜底寿命。对账间隔 30 秒，120 秒给 4 次核对机会；再长就是"对账失效也没人发现" |
| `localNullTtlDivisor` | 4 | 负副本 TTL = `localTtl / 该值` = 30 秒。"不存在"的结论最容易过时 |

### 版本对账

| 参数 | 默认 | 含义 |
|---|---|---|
| `versionCheckInterval` | 30 秒 | 对账间隔 |
| `versionJitter` | 5 秒 | 抖动，打散多节点同时到点 |
| `versionRetryBackoff` | 10 秒 | 失败后的退避 |
| `reconcileBatchSize` | 512 | 每批取多少个 key 的版本 |
| `reconcilePartitions` | 32 | 分桶数 |

### 热点判定

| 参数 | 默认 | 含义 |
|---|---|---|
| `hotThresholdQps` | 50 | 升热阈值（全局 QPS） |
| `coolQps` | 15 | 降温阈值 |
| `hotWindow` | 30 秒 | 统计窗口 |
| `hotWindowSlices` | 30 | 窗口切片数 |
| `maxHotKeys` | 200 | 热 key 上限 |
| `hotSyncInterval` | 20 秒 | 上报间隔 |
| `hotCooldown` | 60 秒 | 降热后的冷却期 |
| `sketchWidthBits` | 14 | CMS 草图宽度 |
| `sketchDepth` | 4 | CMS 草图层数 |
| `candidateCapacity` | 512 | 候选队列容量 |

### 全局协调

| 参数 | 默认 | 含义 |
|---|---|---|
| `coordination` | `GLOBAL` | 是否经中央汇总热度 |
| `globalClientEstimate` | 8 | 节点数估算（用于把全局 QPS 摊到单节点） |
| `globalHotQps` / `globalCoolQps` | 继承本地值 | 全局阈值 |
| `globalDemoteWindows` | 2 | 全局降温需连续命中的窗口数 |
| `globalStaleWindows` | 3 | 全局过期需连续未更新的窗口数 |

### 中央

| 参数 | 默认 | 含义 |
|---|---|---|
| `centralTtl` | 7200 秒 | 正副本寿命 |
| `centralNullTtl` | 300 秒 | 负副本寿命 |
| `centralTtlJitter` | 0.01 | TTL 抖动比例（防雪崩） |
| `failOpen` | true | 中央不可用时降级 |
| `allowNoExpiry` | false | 是否允许 TTL 为 0 表示永不过期 |

**时长的单位统一是秒**，没有例外。面向运维的单位选择（"5 分钟"、"2 小时"）由上层换算好再落进来。

---

## 五、策略读取与自举缓存

`CacheStrategyReader` 是策略的统一读取入口，内部带一个自举缓存（namespace = `_stg_`）。

### 为什么加一层缓存

判定副本新鲜度、算 TTL、看热点阈值，一次请求里策略会被问到好几次。每次都回源数据源等于把数据库放在读路径上。

### 自举缓存存的是属性，不是策略

```java
private final Cache4j<String, CacheStrategyProperty> cacheStrategyCache;
```

值类型必须是 `CacheStrategyProperty`——普通 POJO 能安全落中央。换成 `CacheStrategy` 就会写出 lambda 类名，重启后反序列化失败。

`namespaceOf` 每次都从属性现算 `cacheStrategy()`：**缓存的是"配置"，不是"由配置生成的对象"**。

### `_stg_` 的配置

| 参数 | 值 |
|---|---|
| 本地策略 | `STATIC` |
| 本地 TTL | **5 分钟** |
| 中央 TTL | 5 小时 |
| 对账间隔 | 10 秒 |

**5 分钟是策略变更的生效天花板**：库里改完，`namespaceOf` 最多 5 分钟才看到新值。想更快就调小这个值，代价是更频繁地查库。

---

## 六、版本变更与存储重建

### 必须遵守的约定

> **运维每改一次策略，必须把 `version` 加一。**

本地缓存的容量与 TTL 是容器创建时定死的（Caffeine 的 `maximumSize` / `expireAfterWrite`、`BoundedMap4j` 的容量），运行时改不了。想让新配置生效，只能把存储换掉重建。

而"要不要重建"的判据就是 `version`。只改 TTL 或容量、不动 `version`，本地存储不会重建，配置不会生效——**而且不会有任何报错**，表现为"改了没用"。

### 为什么不用"比较内容"

内容比较要为三十多个字段写等价性判定，还得处理 `Supplier` 何时求值。一个显式的版本号既便宜又明确，也让"我改了什么"这件事有据可查。数据库那一列 `version INT` 就是给它用的。

### 生效范围

| 变更内容 | 是否生效 | 原因 |
|---|---|---|
| 本地策略类型（STATIC ↔ NONE ↔ DYNAMIC） | ✓ | `MixedLocalCache4j` 按传入策略选实例 |
| 阈值类（升降温、窗口） | ✓ | 每次用传入策略现算 |
| 容量类（`localMaxSize` 等） | ✗→✓ | 需重建；`version` 变了才重建 |
| Caffeine 的 TTL / 容量 | ✗→✓ | 同上 |

### 重建的代价

该 namespace 的本地副本**全部丢弃**。这是应该的：旧副本是按旧 TTL、旧容量放进去的，留着只会让行为难以解释。

代价是重建后一阵子回源量上升。策略变更本来就是低频操作，可接受。

### 判据必须是 `version`

不能比策略对象身份——`namespaceOf` 每次都 `property.cacheStrategy()` 返回新对象，比身份会导致每次读都重建，本地缓存永远填不满。

---

## 七、存储策略的三个位置

策略在系统里有三个住处，各有分工：

| 位置 | 存活期 | 作用 |
|---|---|---|
| `CacheBlock` 枚举 | 跟随代码 | 声明"有哪些缓存、默认策略" |
| 策略仓库（数据库） | 持久 | 具体调优参数，运维可改 |
| `_stg_` 自举缓存 | 进程内 5 分钟 | 避免每次操作都查库 |

数据流：

```text
CacheBlock 枚举 ──扫描──┐
                        ├──→ CacheStrategyProperty ──→ CacheStrategy ──→ 各层使用
数据库策略表 ──读取──────┘           ↑
                                     │
                          _stg_ 自举缓存（5 分钟）
```
