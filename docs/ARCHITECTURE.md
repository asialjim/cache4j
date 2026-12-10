# cache4j 架构

## 技术选型

| 决策 | 选择 | 理由 |
|---|---|---|
| 本地容器 | 自实现 `BoundedMap4j` + 可选 Caffeine | Caffeine 的 W-TinyLFU 与准入控制会互相干扰 |
| 中央存储 | Redis（`HASH` 结构 + Lua） | 需要原子条件写、批量取版本 |
| 一致性 | key 级时间戳版本 + 批量对账 | 粒度够细，不需要时钟同步 |
| 热点判定 | 滑动窗口 + CMS 草图 | 固定内存，可衰减 |
| 版本载体 | 中央时钟时间戳 | 多节点安全，无需 epoch |
| 策略存储 | 数据库（`_stg_` 表） | 改配置不发版 |
| 降级 | failOpen 默认开启 | 缓存是性能设施，不是正确性设施 |
| 并发控制 | namespace 级信号量 + CAS | 对账是批量操作，不需要 per-key |
| 依赖 | `core` 零运行时第三方依赖 | 只有 `provided` 的 SLF4J |

### 为什么不直接用 Caffeine 当本地层

Caffeine 是**淘汰器**——key 进来之后靠 W-TinyLFU 决定挤掉谁。`cache4j` 需要的是**准入控制**——在 key 进来之前就判断它够不够热。

两者叠加会互相干扰：外层说"这个 key 该进"，内层说"容量满了，挤掉"。所以 `cache4j` 自己实现了 `BoundedMap4j`（近似 LRU + 容量硬上限），Caffeine 只作为可选容器。

### 为什么中央存储必须是 Redis

需要三个能力：

1. **原子条件写**（`putIfAbsent`）——判定和写入要一次完成
2. **批量取版本**（`HMGET`）——对账要一次拿上千个版本
3. **服务端脚本**（Lua）——条件写要读+判断+写，不能分三次往返

Redis 都支持。且 `HASH` 结构天然适合"一个 namespace 一个 key、field 是编码后的 cache key"的布局。

---

## 一、接口层次

`cache4j` 用四层接口把"能做什么"和"怎么做"分开：

```text
Cache4j<K, V>                    顶层契约：读、写、条件写、失效、清空
  │
  ├── StrategyCache4j<K, V>      绑定一份策略，省去每次调用都传策略
  │     │                        所有操作先取一次 snapshot，全程用同一份
  │     │
  │     ├── LocalCache4j<V>      本地层，key 固定为 Cache4jKey
  │     │     ├── NoneLocalCache4j      （record，无状态）
  │     │     ├── StaticLocalCache4j    兼任版本探测器
  │     │     └── DynamicLocalCache4j   兼任版本探测器 + 热点判定
  │     │
  │     └── CentralCache4j<V>    中央层，跨节点共享，同时是版本产生者
  │           └── （Redis 实现 / 空实现）
  │
  └── Cache4jImpl<K, V>          门面：编排本地与中央
```

**为什么本地接口要固定 `Cache4jKey`**：上层已经把业务 key 编码过、并附上了版本读取器。本地层据此拼 `localKey`，不需要知道原始 key 长什么样。

**为什么 `StaticLocalCache4j` / `DynamicLocalCache4j` 兼任 `Cache4jKeyVersionDetector`**：本地有副本就要能判断新鲜度。版本表就挂在这些实现上，需要版本探测器的地方直接要它就行，不必再拆一个对象。

---

## 二、模块依赖

```text
cache4j-core                         无第三方运行时依赖（SLF4J 为 provided）
│
├── cache4j-local                    → core
│   └── cache4j-local-caffeine       → local
│
├── cache4j-central                  → core
│   └── cache4j-central-redis        → central
│
├── cache4j-spring                   → core, local, central
│   └── cache4j-spring-redis         → spring, central-redis
│
└── cache4j-spring-starter-caffeine-redis
      → local-caffeine, spring-redis, spring
```

方向严格向下，没有环。`cache4j-core` 不知道 Redis、不知道 Caffeine、不知道 Spring。

---

## 三、一次读的完整路径

```text
① cache.get(key, loader)                          [Cache4jImpl]
   │  key → Cache4jKey(namespace, encodedKey, versionSupplier)
   ▼
② localCache4j.getWithRevision(k, () -> central.get(k, loader, snap), snap)
   │                                                     [AbstractDynamicLocalCache4j]
   ├─ read(k, snap)
   │    ├─ access(encodedKey, snap)      ← 唯一一次频次统计
   │    │    ├─ 已热 → 待上报增量 +1
   │    │    └─ 未热 → 草图 +1，达阈值则升热
   │    ├─ syncIfNeeded(snap)            ← 跑批上报中央热度（懒触发）
   │    ├─ 冷 key → 返回 admitted=false，直接 Miss
   │    └─ 热 key → versioned(k) → load(localKey)
   │
   ├─ 命中（含负副本）→ 返回
   │
   └─ 未命中 → 调 loader ↓
        ▼
③ centralCache4j.get(k, loader, snap)             [AbstractCentralCache4j]
   ├─ lookup(k, snap) → 命中则返回（带版本）
   └─ 未命中 → singleFlight.once(centralKey, () -> loadAndFill(...))
        ├─ 双检：可能已被别人写入
        ├─ loader.get()                   ← 真正的数据源调用
        ├─ putAndGetRevision(k, v, snap)  ← 写中央，拿版本
        └─ 返回 Lookup.Hit(rev, v) / Negative(rev)
   ▲
   │  回到 ②，用返回的 Lookup 里的版本回填本地
   └─ admitted 为真才回填；版本有效则走 putWithRevision（值与版本同源）
```

**三个要点**：

**① 频次统计只在 `read` 里做一次。** 写路径不产生读频次——热 key 统计的是"被读了多少次"，目的是保护中央缓存；写无论怎么做都保护不了中央。

**② 单飞在中央层，不在本地层。** 本地读是内存哈希，不值得合并；"中央 miss + 回源"这一段的代价值得。放在中央层还有个好处：本地命中时不经过它，不给常态路径加开销。

**③ 版本只在"中央回源"和"中央写入"两处产生。** 业务 loader 不知道版本，所以本地层的 loader 签名是 `Supplier<Lookup<V>>`（而不是 `Supplier<V>`）——这是它和 `Cache4j.get` 的参数类型不同的原因，两者擦除后签名相同，无法重载，只能不同名。

---

## 四、一次写的完整路径

```text
cache.put(key, value)                             [Cache4jImpl]
  │
  ├─ long rev = centralCache4j.putAndGetRevision(k, v, snap)
  │    └─ Lua: 写数据 + 推进版本（原子的），返回新版本
  │
  ├─ rev == 0 → 中央没写成功（failOpen 降级），直接返回，不碰本地
  │              否则会出现"只有本节点能看到的新值"
  │
  └─ localCache4j.putWithRevision(k, v, rev, snap)
        ├─ NONE    → 什么都不做（走接口 default 空实现）
        ├─ STATIC  → 记版本表 + 写副本
        └─ DYNAMIC → 先判 hot()（纯查询，不计频次），已热才写
```

**顺序不能反**：中央是权威，本地只是副本。先写本地再写中央，中途失败就留下"本地有新值、中央还是旧值"的分裂状态，而别的节点读到的仍是旧的。

**版本必须来自中央的写入返回值**，不能写完再查——查到的可能已是别人更新的版本，本地就会拿着这次的值配别人的版本，对账时自认为新鲜。

---

## 五、`Lookup`：三态 + 版本

```java
public sealed interface Lookup<V> permits Hit, Negative, Miss {
    record Hit<V>(Long version, V value)      // 有值
    record Negative<V>(Long version)          // 确认不存在（负副本）
    record Miss<V>()                          // 没有副本
}
```

**为什么不是 `Optional`**：读有三种结论，`Optional` 只能表达两种。"确认不存在"与"没读到"必须分开——前者要用来写负副本防穿透，后者只是这次没命中。

**`Negative` 也带版本**：负副本同样要参与对账。如果它不带版本，就没法判断"我手里这个'不存在'的结论还成不成立"。

**`version` 允许为 `null`**：表示调用方也不知道版本（比如业务自己传了个 loader）。这时本地层退回"自己算版本"的老路，而不是凭空编一个——编出来的版本会让对账彻底失去意义。

---

## 六、key 编码

一个业务 key 在系统里有三种形态：

| 形态 | 形状 | 用途 |
|---|---|---|
| 业务 key | `1001` | 调用方传入 |
| 编码后 | `任何字符串` | 经 `KeyEncoder` 处理，可安全放进 HASH field |
| 本地 key | `C4J-L1:{namespace}:{key}:{version}` | 本地容器的 key，**带版本** |
| 中央 key | `C4J-L2:{namespace}:#{hash}:{key}` | Redis 的 key，**不带版本、带 hash tag** |

**本地带版本**：版本一变 `localKey` 就变，旧副本自然不命中——把"失效"变成"自然不命中"，省掉一次遍历清理。

**中央不带版本**：中央是所有节点共享的唯一一份，版本单独存在每 namespace 的 `__rev` HASH 里。这样对账时只读版本、不读数据值，代价小得多。

**`#{hash}` 是 Redis Cluster 的 hash tag**：把 namespace 的 CRC16 取模 16384 包进 `#{}` 后，同一 namespace 的所有 key 落在同一个槽——写入要在一个 Lua 里同时改数据与版本，而 Cluster 只允许单次脚本操作同槽内的 key。

详见 [CENTRAL.md](CENTRAL.md)。

---

## 七、线程模型

**没有自建线程池。** 所有异步动作都在调用方线程上惰性完成：

- 热度上报：`syncIfNeeded` 由读路径触发，跑批上报到中央
- 版本对账：到点后的**那一次**访问由当前线程执行批量核对
- 冷却清扫：摊销到单次读上

这么做的好处是不会因为库内部起线程而让使用者难以排查（线程名、生命周期、关闭时机都是调用方的）。代价是"维护动作"的时机不精确——但缓存维护本来就不需要精确。

---

## 八、并发控制

| 场景 | 手段 |
|---|---|
| 请求合并 | `ConcurrentHashMap.putIfAbsent` 抢占 + `CompletableFuture` 广播（**无锁**） |
| 本地容器 | 单锁 `synchronized`（`BoundedMap4j` / `BoundedSet4j`） |
| 存储重建 | `AtomicReference` 无锁读 + 重建时 `synchronized` + 双检 |
| 中央原子性 | Redis Lua 脚本（判定与写入在存储侧一次完成） |

`BoundedMap4j` 用单锁而不是无锁结构，是刻意的取舍：单个操作都在微秒级，串行的代价可忽略，换来的是省掉一堆一致性推理。
