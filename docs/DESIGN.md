# cache4j 设计决策

记录"为什么这样做"，以及被放弃的替代方案。细节实现见各主题文档。

---

## D1：为什么只让热点占本地空间

**替代方案**：全量两层缓存——本地缓存所有 key 的副本。

**否掉的原因**：本地缓存必须**有界**，否则堆会爆。有界就意味着淘汰，而淘汰策略决定了"哪些 key 值得留在本地"。

| 策略 | 问题 |
|---|---|
| LRU / LFU（Caffeine 默认） | 淘汰是**被动**的——key 先进来占了位置，被挤出去才发现不值得 |
| 全量 + 大容量 | 堆压力、GC 压力，且大部分 key 是冷的 |

`DYNAMIC` 策略的思路是**准入控制**：不是"进来再淘汰"，而是"够热才进来"。

```text
读请求 → 滑动窗口计数 → CMS 草图估算全局频次 → 超过阈值才写入本地
```

**代价**：热点判定需要额外计算，且判定有延迟（冷 key 要多读几次才被认为热）。

**收益**：本地容量与 keyspace 大小**解耦**。100 万 key 的库，本地只存几千个热 key。

---

## D2：为什么热点判定用 CMS 草图而不是精确计数

**替代方案**：`ConcurrentHashMap<String, AtomicLong>` 精确计数。

**否掉的原因**：

1. **内存无界** — 每个访问过的 key 都要留一条记录，正是要避免的事
2. **需要衰减** — 计数只增不减，昨天的热点会永远占着位置

CMS（Count-Min Sketch）草图：

- **固定内存** — 无论多少 key，草图大小恒定
- **可衰减** — 定期把计数右移一位（除以 2），旧热点自然淡出
- **有误差** — 可能高估（哈希冲突），但不会低估

对"热点判定"这个用途，**高估是可接受的**——多缓存几个 key 的代价远小于漏掉热点。

---

## D3：为什么需要多节点校准

单节点的读频次不代表全局。

```text
节点 A：key=user:1 读了 100 次  ← A 分配了 60% 的流量
节点 B：key=user:1 读了 5 次    ← B 分配了 40%
```

如果各自判定，A 认为它是热点（正确），B 认为不是（但它确实承载 40% 流量）。

`coordination=GLOBAL`（默认）的做法：定期把本地草图上传到中央汇总，再拉回全局估算值。

**代价**：额外的中央读写。所以有 `coordination=LOCAL` 可以在"流量分布均匀"的场景关掉。

---

## D4：为什么用 key 级版本而不是 namespace 级

**替代方案**：一个 namespace 一个版本号，任何写都 bump 整个 namespace。

**否掉的原因**：粒度太粗。

```text
写 user:1  →  bump "user:detail" 版本
          →  节点上所有 user:* 的本地副本全部失效
```

100 万用户的库，改一个用户要清掉所有节点的本地缓存。这等于本地缓存几乎没有价值。

**现在**：`__rev` HASH 里每个 key 一个版本：

```text
HSET __rev:user:detail  <encodedKey>  <revision>|<expireAt>
```

写 `user:1` 只改 `user:1` 的版本，其他 key 的本地副本不受影响。

**代价**：`__rev` HASH 的 field 数等于该 namespace 的 key 数。用 HMGET 批量核对（见 D5）。

---

## D5：为什么对账是批量而不是逐条

**替代方案**：每个本地 key 单独 `HGET __rev <key>` 校验。

**否掉的原因**：网络往返次数等于本地 key 数。

本地存 5000 个 key，逐条校验就是 5000 次 RTT——即使每次 0.2ms，也要 1 秒，且期间阻塞。

**现在**：按 namespace 分批 `HMGET __rev <key1> <key2> ... <key1000>`：

- 一次 RTT 核对 1000 个 key
- **只取版本，不取数据**
- 版本不一致 / 缺字段 / `expireAt` 已过 → `local.evict`

5000 个 key 只需 5 次 RTT。

---

## D6：为什么不用 `HGETALL` 拉全量版本

**替代方案**：`HGETALL __rev:user:detail` 一次拿所有版本。

**否掉的原因**：**载荷跟中央的 keyspace 走，而不是跟本地存了多少走**。

```text
本地存了 5000 个 key
中央 namespace 有 100 万个 key

HGETALL       → 传输 100 万条记录（绝大部分与本地无关）
HMGET 5000 个 → 传输 5000 条
```

**而且 `HGETALL` 丢掉了"本地有、中央没有 = 已删除"这个信号**——全量拉回来后，得自己对比才知道哪些被删了。

`HMGET` 的语义天然表达这个：缺字段就是不存在。

---

## D7：为什么对账信号量属于 namespace 而不是 key

```text
nextSyncAtNanos + syncing CAS
```

放在 namespace 级别，因为**对账本身就是 namespace 级的批量操作**。

如果每个 key 一个信号量：

- 5000 个 key 就要 5000 个 `AtomicLong` + 5000 个 CAS
- 实际上一次批量对账就覆盖了所有 key

namespace 级信号量让"到点后由当前线程执行一次批量对账"成为可能，其他线程直接跳过。

---

## D8：为什么 `evict` 不保留版本（tombstone）

**替代方案**：删除时留一个墓碑，版本继续递增。

**否掉的原因**：**缺字段本身就表示已删除**。

```text
对账时 HMGET __rev <keys>
    ├─ 返回版本      → 存在，比对版本
    ├── 返回 nil     → 已删除，local.evict
    └─ expireAt 已过 → 已过期，local.evict
```

如果留墓碑：

- `__rev` HASH 只增不减（HLEN 不再等于存活 key 数）
- 需要额外的墓碑清理策略（定时扫、TTL）

现在 `HLEN __rev` 恒等于存活 key 数（加上一个对账周期的滞后），不需要任何清理。

---

## D9：为什么不 per-entry 校验而是批量对账

早期设计是"每次本地命中都校验中央版本"。否掉了。

**问题**：本地缓存的价值就是"不走网络"。每次命中都要校验，等于退化成"每次都查中央"，只是省了数据序列化。

**现在**：到点后批量对账。

```text
本地命中 → 直接用，不校验
        ↓（每 N 秒）
到点 → 当前线程执行一次批量对账 → 有变化的 key 被 evict
```

**代价**：最多 N 秒的不一致窗口。

**为什么可接受**：两层缓存本来就不是强一致方案。需要强一致的数据应该用 `LocalStrategy.NONE`（不吃本地副本）。

---

## D10：为什么版本用时间戳而不是自增计数

```lua
local newRev = math.max(now_millis, cur + 1)
```

用中央时钟的时间戳：

- **不需要时钟同步** — 比较只看"不相等"，不看大小
- **不需要 epoch 基数** — 多节点各自递增会撞号
- **天然单调** — 时间不会倒退（有个 `cur + 1` 兜底防止同一毫秒）

**自增计数的问题**：多节点同时写同一个 key，各自 `INCR` 得到不同值，但顺序可能与实际写入顺序相反。

时间戳 + `max(now, cur+1)` 保证了：

- 后写的一定有新版本（除非时钟真的倒退，这时 `cur+1` 兜底）
- 比较时只看是否相等——两个节点读到不同版本就知道有变化

---

## D11：为什么 `CacheStrategy` 用 `Supplier`

```java
public interface CacheStrategy {
    Supplier<Duration> ttl();
    // ...
}
```

**问题**：策略存在库里（`_stg_` 表），读取需要 IO。如果 `CacheStrategy` 直接返回值，每次构造策略都要查库。

`Supplier` 让"读库"延迟到真正用的时候，且可以缓存。

**代价**：必须有两个形态——`CacheStrategy`（延迟）和策略快照（已解析）。

见 [STRATEGY.md](STRATEGY.md)。

---

## D12：为什么策略存库而不是配置文件

```text
_stg_ 表：namespace, strategy_json, version
```

**配置文件的局限**：

- 改配置要发版 + 重启
- 多实例重启时间不一致，期间行为不一致
- 无法针对单个 namespace 灰度

**存库的收益**：

- 改策略立即生效（下次读取时）
- 版本变更触发本地存储重建
- 可以做管理界面

**代价**：多了一次数据库依赖。所以有"自举缓存"——策略本身也缓存起来。

---

## D13：为什么策略变更要重建本地存储

```text
namespace "user:detail"：DYNAMIC → STATIC
```

本地缓存里存的是**旧策略下筛选的热点**。切到 `STATIC` 后，所有 key 都该在本地，但已经有的只有热点。

**不重建的后果**：非热点 key 永远不会被缓存（因为重建逻辑只在启动时跑），`STATIC` 退化成了 `DYNAMIC`。

**重建时的判据是 `version`**：

```text
策略快照的 version 变了 → 清空本地 → 按新策略重新填充
```

不用"比较内容"（新旧策略的字段逐一比对），因为：

- 字段可能增删，比较逻辑要跟着改
- 无法表达"虽然字段相同但语义变了"

显式的 `version` 让使用者自己决定"这次改动要不要触发重建"。

---

## D14：为什么 TTL 加抖动

```text
实际 TTL = 配置 TTL × (1 + random(0, jitter))
```

**问题**：一批 key 同时写入、同样的 TTL，会在同一时刻**同时过期**。之后的请求全部穿透到数据源——雪崩。

**抖动**把过期时间打散。`jitter` 通常取 0.1~0.2（10%~20%）。

**为什么不是固定值**：固定值只能错开一个固定量，如果 key 的写入时间本身就集中，过期时间还是集中。

---

## D15：为什么负副本（缓存空值）

**问题**：查一个不存在的 key，每次都穿透到数据源。

```text
GET user:999999  → 未命中 → 查库 → 不存在
GET user:999999  → 未命中 → 查库 → 不存在   ← 每次都查库
```

**负副本**：把"确认不存在"也缓存起来，用短 TTL（如 30 秒）。

**风险**：数据库刚插入这个 key，但缓存里还是"不存在"，30 秒内查不到。

**为什么可接受**：新建的数据通常不会立刻被高频查询。真有这个需求，写入时主动 evict。

---

## D16：为什么 `putIfAbsent` 要在存储侧原子完成

```java
// 不这么做
if (cache.get(key) == null)       // ← 竞态窗口
    cache.put(key, value);
```

两个线程都通过 `get == null`，都执行 `put`，后写的覆盖先写的。

**现在**：判定和写入在 Redis 侧用 Lua 一次完成：

```lua
local cur = redis.call('HGET', dataKey, field)
if cur then return 0 end          -- 已存在，不写
redis.call('HSET', dataKey, field, value)
```

**为什么不能用 `SETNX`**：`cache4j` 的中央存储用的是 HASH（一个 namespace 一个 key，field 是编码后的 key）。`HSETNX` 只能判断 field 是否存在，但还需要同时更新版本、TTL 等，所以要用 Lua 一次做完。

---

## D17：为什么 failOpen 默认开启

```yaml
cache4j:
  central:
    fail-open: true
```

中央缓存不可用时，按**未命中**处理——继续查数据源。

**替代方案**：fail-fast，直接抛异常。

**否掉的原因**：缓存是**性能设施**，不是**正确性设施**。中央缓存挂了，业务应该变慢，不该挂掉。

**注意**：failOpen 时有雪崩风险——所有请求都穿透到数据源。所以要有：

- 熔断（数据源侧）
- 限流
- 告警

`cache4j` 只负责"不抛异常"，后三件事由使用方负责。

---

## D18：为什么本地容器要自己实现有界 Map

`cache4j-local` 提供一个 `BoundedMap4j`，而不是直接用 `ConcurrentHashMap`。

`ConcurrentHashMap` 没有容量上限——热点判定失效时（比如流量突然全部打到新 key），本地会无限增长。

`BoundedMap4j` 的取舍：

- **分段锁**（类似 JDK 7 的 `ConcurrentHashMap`）而不是全局锁
- **近似 LRU**（不维护精确的访问顺序链表，避免每次读都改链表）
- **容量硬上限**，超了就淘汰

**为什么不用 Caffeine 直接当容器**：Caffeine 有自己的淘汰器（W-TinyLFU），而 `cache4j` 的准入控制已经在外层做了判定。两层淘汰策略会互相干扰——外层说"这个 key 该进"，内层说"容量满了，挤掉"。

---

## D19：为什么 `CacheBlock` 强制枚举

```java
public enum UserCache implements CacheBlock {
    USER_DETAIL("user:detail", "用户详情", LocalStrategy.DYNAMIC);
}
```

**替代方案**：`Map<String, CacheBlock>` 或注解声明。

**否掉的原因**：拼错 `cacheName` 是最常见的错误。

```java
@Cacheable(cacheNames = "user:detaill")     // 多一个 l
```

用枚举时，`CacheBlock` 的构造器参数拼错只影响一处，且枚举常量引用有编译检查。

而且枚举让"有哪些缓存块"一目了然——不用翻散落各处的注解。

---

## D20：为什么 `@Cacheable(sync = true)` 才走请求合并

Spring 的 `@Cacheable` 默认行为是 `get → 调方法 → put`，**不经过** `cache4j` 的 loader 通道。

只有 `sync = true` 时才走 `lookup(key, loader)`——单飞 + `sourceLoadCount` 统计。

**这是 Spring 的语义**，不是 `cache4j` 的选择。默认行为下 `cache4j` 只能做普通的 get/put，无法合并并发请求。

如果需要请求合并，必须显式写 `sync = true`。

---

## 相关文档

- [ARCHITECTURE.md](ARCHITECTURE.md) — 总体架构与数据流
- [LOCAL.md](LOCAL.md) — 热点判定与版本对账的实现细节
- [CENTRAL.md](CENTRAL.md) — Redis 侧的 key 布局与 Lua 脚本
- [STRATEGY.md](STRATEGY.md) — 策略模型
- [COMPARISON.md](COMPARISON.md) — 与其他方案的对比
