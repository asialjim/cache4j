# 与其它方案的关系

`cache4j` 经常被问到三个"那和 XXX 有什么区别"。这三者分属不同层，不是同层竞品：

```text
┌─────────────────────────────────────────────┐
│  应用代码：@Cacheable / cache.put / lookup    │
├─────────────────────────────────────────────┤
│  Spring Cache 抽象        ← cache4j 实现这一层 │
│  (Cache / CacheManager)                      │
├─────────────────────────────────────────────┤
│  两层编排 + 一致性        ← cache4j 的核心    │
│  (本地副本 / 中央版本 / 热点判定 / 请求合并)  │
├─────────────────────────────────────────────┤
│  存储实现                                    │
│  ├─ Caffeine（本地）   ← cache4j 用它做实现    │
│  └─ Redis（中央）      ← cache4j 用它做实现    │
└─────────────────────────────────────────────┘
```

- **Caffeine** 是本地存储实现，`cache4j` 用它
- **Spring Cache** 是抽象层，`cache4j` 实现它
- **热点探测方案（hotkey）** 是同类能力，`cache4j` 用不同思路做
- **hotkey vs cache4j 才是真正的同层对比**

---

## 一、与 Caffeine

### 关系：上下层，不是竞品

`cache4j-local-caffeine` 就是"用 Caffeine 做本地层"。配置上也能看到：

```java
this.cache = Caffeine.newBuilder()
        .maximumSize(maxSize)
        .expireAfter(new Expiry<String, Stored<V>>() { ... })
        .build();
```

`cache4j` 只加了两个东西：**共享的中央层**与**跨节点的热点判定**。

### 关键差异

| 维度 | Caffeine 单独用 | cache4j + Caffeine |
|---|---|---|
| 作用范围 | 单进程 | 多节点共享一致视图 |
| 淘汰判据 | W-TinyLFU（**本进程**的访问模式） | 跨节点热度（CMS 草图 + 中央汇总） |
| 副本一致性 | 无 | 版本对账 |
| 跨节点失效 | 无法做到 | 版本变更即失效 |
| 请求合并 | `AsyncCache` 有类似能力，但需自己做 | 内置单飞 |

### 一个必须承认的差距

**Caffeine 的 W-TinyLFU 比 `cache4j` 的 CMS 草图更成熟。**

W-TinyLFU 有窗口缓存（应对突发）、频率草图（应对长尾）、自适应准入概率，是工业界调优过很多年的算法。`cache4j` 的 `FrequencySketch` 是个朴素的 CMS（4 层、14 位宽），只做到"高估不漏"。

为什么还需要自己的判定？因为 **W-TinyLFU 依据的是"本进程的访问模式"**，而多节点部署时，同一个 key 的请求被负载均衡打散，每个进程看到的都只是局部——一个全局热点在单进程里可能根本排不进高频。所以 `cache4j` 必须把频次汇总到中央再裁决，这层信息 Caffeine 拿不到。

**所以取舍很清楚**：

- **单节点** → 直接用 Caffeine，更简单、算法更优
- **多节点** → 需要跨节点热度与版本一致性，才值得引入 `cache4j`

---

## 二、与 Spring Cache

### 关系：`cache4j` 实现 Spring Cache 抽象

```java
public final class Cache4jCache implements Cache { ... }
public final class Cache4jCacheManager implements CacheManager { ... }
```

所以 `@Cacheable` / `@CachePut` / `@CacheEvict` 直接可用，方法体不需要任何缓存代码。这一层不是"替代 Spring"，而是"给 Spring 提供一个实现"。

### 与 Spring 自带实现的差异

| 实现 | 层级 | 淘汰 | 跨节点一致性 |
|---|---|---|---|
| `ConcurrentMapCache` | 进程内 Map | 无（只能手动清） | ✗ |
| `CaffeineCache` | 单层 Caffeine | W-TinyLFU | ✗ |
| `RedisCache` | 单层 Redis | Redis TTL | ✓（本身就是共享的） |
| **`cache4j`** | **本地 + 中央两层** | 跨节点热度 | ✓ 版本对账 |

### 与 `CompositeCacheManager` 的关键差异

这是最容易被混淆的一点。Spring 的 `CompositeCacheManager` 也能组合多个 `CacheManager`，但它的语义是**"依次尝试找到这个 cacheName"**：

```text
CompositeCacheManager：先问 CaffeineCacheManager "你有 user:detail 吗？"
                     没有 → 再问 RedisCacheManager
                     → 用找到的那一个
```

它不会做"本地未命中 → 查中央 → 回填本地 → 后续命中本地"这件事。选定了哪个 `Cache`，全程就用那一个。

`cache4j` 的编排是：

```text
本地命中 → 返回
本地未命中 → 中央（带请求合并）→ 回源 → 写回中央 → 按策略回填本地
```

**这是"分层"与"选择"的区别。**

### `sync = true` 的实现方式

Spring 的 `@Cacheable(sync = true)` 把并发控制的责任交给 `Cache` 实现——它自己不保证"只执行一次"，而是要求你保证。

- Spring 自带的 `CaffeineCache` 用 `Caffeine` 的 `get(key, mappingFunction)` 做到这点
- `cache4j` 用中央层的请求合并做到

两者都符合契约，但 `cache4j` 有个 3 秒超时——超过后等待者降级为自己执行，"最多一次"不再成立（见 [SPRING.md](SPRING.md)）。

### 一个 Spring 生态上的差距

Spring 的 `RedisCache` 支持**缓存级 TTL**、**批量 `clear`**、**`CacheErrorHandler`** 等一堆特性，且有大量生产验证。`cache4j` 只实现了 `Cache` 接口最核心的七个方法。

---

## 三、与 hotspot / hotkey 方案

> 这里的"hotkey"泛指**热点 key 探测**这一类能力：Redis 4.0+ 的 LFU（`OBJECT FREQ` / `redis-cli --hotkeys`），以及 JD-hotkey、有赞 hotkey 这类独立中间件。

### 共同目标

都是"**识别热点，只缓存热点**"。全量缓存会被长尾撑爆，这条路上大家的判断一致。

### 关键差异

| 维度 | 典型 hotkey 方案 | cache4j |
|---|---|---|
| **所在位置** | 独立的服务/代理层，或 Redis 自身 | **客户端进程内**，无额外部署 |
| **探测手段** | LFU 计数、代理层拦截统计、独立服务聚合 | 本地 CMS 草图 + 滑动窗口，跑批上报 Redis |
| **拿到热 key 后** | 通常**推送到**客户端的本地缓存 | 本地**自己升热**，不需要下发 |
| **额外组件** | 需要部署和维护 | 无（复用中央 Redis） |
| **与缓存的耦合** | 松耦合：热点探测是独立能力 | **紧耦合**：热点判定就是缓存策略本身（`LocalStrategy.DYNAMIC`） |

### 设计上的一个不对称：升热本地判，降热中央判

这是 `cache4j` 与多数 hotkey 方案最不同的地方。

**升热可以本地判**：本节点看到的流量是全局流量的子集。本地达到阈值 → 全局一定达到 → 可以放心升热。

**降热必须中央判**：本节点看到的访问量下降，可能只是因为请求被负载均衡打到了别的节点，不代表全局变冷。所以 `coordination=GLOBAL` 时，本地只认中央返回的 `HotKeyStatus.COOLING`。

这个不对称避免了"某节点因为分到流量少就把全局热点降掉"的错误——而这正是分布式热点判定最容易踩的坑。

### 什么时候该用独立 hotkey 中间件

`cache4j` 的方案有明确边界：

| 场景 | 建议 |
|---|---|
| 就用 Java + Spring，想少一个组件 | `cache4j` 内置的判定够用 |
| 技术栈混杂（Go / Python / Java 都要） | 独立 hotkey 中间件 |
| 需要**秒级**热点识别（大促压测、突发热点） | 独立中间件（`cache4j` 受 `hotSyncInterval` 默认 20 秒限制） |
| 热点判定的**准确性**要求极高 | 独立中间件（CMS 草图只是"高估不漏"，不保证精确） |
| 不想让业务进程承担判定开销 | 独立中间件（`cache4j` 的草图计算在调用线程上） |

---

## 四、一句话总结

| 如果你…… | 用 |
|---|---|
| 只要进程内缓存，单节点 | **Caffeine** |
| 要分布式缓存，能接受单层 | **Spring 的 `RedisCache`** |
| 要两层，且能接受自己写编排 | Spring 的 `CaffeineCache` + `RedisCache` 手工组合 |
| 要两层 + 跨节点热点 + 版本一致，且用 Java/Spring | **`cache4j`** |
| 技术栈混杂，或需要秒级热点识别 | 独立 hotkey 中间件 + 各自的缓存库 |

`cache4j` 的位置很明确：**给 Java/Spring 技术栈的团队，提供"两层缓存 + 跨节点一致性"这一整套，而不是让你自己拼**。它不试图在所有维度上做到最好——单论本地淘汰算法不如 Caffeine，单论热点识别精度不如专业中间件，单论生态不如 Spring 自带实现。

它换来的是一致性：版本、热点、失效规则在两层之间是同一套语义，不用自己在业务代码里维护三套规则之间的关系。
