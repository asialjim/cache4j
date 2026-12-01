# 中央缓存

中央层是**跨节点共享的唯一权威副本**，同时也是**版本的产生者**。

本文对应模块 `cache4j-central`（骨架）与 `cache4j-central-redis`（Redis 实现）。

---

## 一、key 布局

一个 namespace 在 Redis 里占三类 key，全部落在**同一个 hash slot**：

```text
C4J-L2:{namespace}:#{hash}:{key}              数据
C4J-L2:{namespace}:#{hash}:__rev              版本 HASH（field = 业务 key）
C4J-L2:{namespace}:#{hash}:__hotkey:{window}  热度 HASH（按窗口分段）
```

`#{hash}` 是 `CRC16(namespace) % 16384` 的 5 位十六进制。

### 为什么需要 hash tag

Redis Cluster 只允许**单次 Lua 脚本操作同一个槽内的 key**。而写入必须在一个脚本里同时改数据与版本——否则中途失败会留下"数据更新了但版本没变"，于是所有节点都认为自己的旧副本还是新的，而且永远发现不了。

把 namespace 的哈希包进 `#{}` 后，同一 namespace 的所有 key 落在同一槽，脚本才能跨 key 原子操作。

代价是热点会集中在一个节点上，换来的是"版本与数据永远一致"。对缓存的元数据来说这个交换是划算的。

### 为什么版本单独存

不放 value envelope 里，而是单独一个 HASH：

- 对账时**只读版本、不读数据值**，载荷跟本地 `maxSize` 走，而不是跟该 namespace 的 key 总数走
- 缺 field 天然表示"已删除"（`evict` 时 `DEL` 数据 + `HDEL` field），不需要 tombstone

### 数据 key 不带版本

与本地相反。中央是所有节点共享的唯一一份，同一个逻辑 key 只能有一个值。版本另行记录。

---

## 二、版本机制

### 值是中央时钟时间戳（毫秒）

```lua
local cur = redis.call('HGET', KEYS[2], field)
local rev = nowMillis                                     -- nowMillis 来自 redis.call('TIME')
if cur then
    local curRev = tonumber(string.match(cur, '^(%d+)'))
    if curRev and curRev >= rev then
        rev = curRev + 1
    end
end
```

**为什么不用自然数计数器**：计数器需要维护"当前最大值"，而时间戳天然单调。取 `max(now, cur + 1)` 保证即使时钟回拨也不会产生重复版本。

**为什么用中央时钟而不是本地**：本地时钟不可信——没同步 NTP、容器长期漂移、云主机迁移跳变都会让它偏。

**为什么不需要各节点时钟同步**：版本比较只看**相不相等**，不做大小比较。所以不需要 epoch 基数、不需要向量时钟、不需要考虑 24 天回绕。

### `__rev` 的 value 格式

```text
<revision>|<expireAtMillis>
```

对账时 `expireAt` 已过的 field 会被批量 `HDEL`，所以不需要额外的清理策略（不用 `HRANDFIELD`、不用整表 TTL）。

---

## 三、Lua 脚本

全部集中在 `RedisScripts4j`。每段都以 `TIME` 开头取中央时钟。

| 脚本 | 作用 | 原子性保证 |
|---|---|---|
| `READ_WITH_REVISION` | 值与版本一次取回 | 避免"值和版本来自两个不同时刻" |
| `WRITE_WITH_REVISION` | 写值 + 推进版本，返回新版本 | 避免"数据更新了但版本没变" |
| `WRITE_IF_ABSENT_WITH_REVISION` | 条件写，已存在时把旧值一起带回 | `EXISTS` 判定与 `SET` 必须同脚本 |
| `DELETE_WITH_REVISION` | 删值 + 删版本 field | 两者必须同生共死 |
| `ACCUMULATE_HOTKEY` | 按窗口累加热度 | 窗口由中央时钟划分 |
| `READ_HOTKEY` | 批量读窗口热度 | — |

### 条件写的特殊之处

```lua
if redis.call('EXISTS', KEYS[1]) == 1 then
    local payload = redis.call('GET', KEYS[1])
    local cur = redis.call('HGET', KEYS[2], field)
    local rev = 0
    if cur then ... end
    return { 0, payload or '', rev }
end
-- 后面才是 SET + HSET
return { 1, '', rev }
```

**顺手把旧值读出来**，是为了避免调用方拿到"已存在"之后再读一次——一次条件写变成两次往返。而"判存在"和"取值"本来就在同一个脚本的事务里，一起返回是零成本的。

**已存在时不动版本**：没写数据就没有新版本，平白推进只会让其他节点的副本无谓失效一次。

---

## 四、对外 API

```java
public interface CentralCache4j<V> extends StrategyCache4j<Cache4jKey, V> {

    Lookup<V> get(Cache4jKey key, Supplier<V> valueLoader, CacheStrategy strategy);

    long putAndGetRevision(Cache4jKey key, V value, CacheStrategy strategy);

    Lookup<V> putIfAbsent(Cache4jKey key, V value, CacheStrategy strategy);
}
```

| 方法 | 语义 | 返回值含义 |
|---|---|---|
| `lookup` | 只读，不回源 | 三态 + 版本 |
| `get` | 未命中时回源，**带请求合并** | 三态 + 版本 |
| `putAndGetRevision` | 无条件写 | 新版本；`0` = failOpen 降级 |
| `putIfAbsent` | 条件写 | `Miss` = 写成功；`Hit`/`Negative` = 已存在（带旧值与版本） |

### `0` 这个特殊返回值

`putAndGetRevision` 在中央不可用且已按 `failOpen` 降级时返回 `0`，而不是抛异常。

这个 `0` 是有意义的信号：**调用方据此不要更新本地副本**。中央都没写成功、本地却更新了，就会出现"只有本节点能看到的新值"——多节点下必然读出不一致，而且极难排查。

---

## 五、请求合并（单飞）

### 解决的场景

热点 key 失效的瞬间，并发的 N 个读请求会同时未命中，然后各自去回源。数据源在那一刻承受的正是它最不该承受的峰值。

```java
return singleFlight.once(key.centralKey(), () -> loadAndFill(key, valueLoader, strategy));
```

同一个 key 只有一个线程执行 loader，其余等待并**复用它的结果**。

### 为什么不是"加锁"

锁保护的是数据结构不被写坏（`BoundedMap4j.put` 里已经有 `synchronized`），但 N 个线程照样会依次穿过 miss 分支各查一次数据源。

**加锁解决"并发安全"，单飞解决"重复计算"**，是两件事。

实现上也没有用 `synchronized`，而是 `ConcurrentHashMap.putIfAbsent` 抢占——用一把全局锁会把不同 key 也串起来，那是拿一个更大的问题去换一个小问题。

### 为什么放在中央层

| 跳 | 代价 | 值得合并吗 |
|---|---|---|
| 本地 miss → 打中央 | 一次 Redis 往返，亚毫秒 | 边际；而且能并行 |
| 中央也 miss → **回源** | 一次 SQL，毫秒到几百毫秒 | **值得** |

放在中央层还有个附带的准确：本地命中时压根不经过它，不给常态路径加开销。

### 三个容易漏掉的细节

**① 异常也要广播** —— 抢占者失败时让所有等待者收到同一个异常，而不是各自再试一次。后者等于把 N 次回源变成 N+1 次。异常不留存，下一个请求会重新尝试。

**② 移除要用两参 `remove(key, mine)`** —— 只有占位仍属于自己时才移除。单参版会把"我完成之后别人刚放进去的新占位"一起删掉，等于给后续请求开了个后门。

**③ 等待必须有超时** —— 抢占者若卡在数据源上不返回，无超时的等待会把所有并发请求一起拖住。

超时后本次调用**降级为自己加载**。这个取舍要说清楚：单飞的目标是**省掉重复回源**，不是**保证只回源一次**。当"只回源一次"要以"阻塞所有请求"为代价时，就该放弃它。

### 与 `@Cacheable(sync = true)` 的关系

Spring 的 `sync = true` 把单飞责任交给 `Cache` 实现（它自己不再编排 `get` + 调用 + `put`）。`cache4j` 通过中央层的单飞满足这个契约——业务方法在 3 秒内返回时，`Callable` 只执行一次。

超过 3 秒则等待者降级为自己执行，**"最多一次"不再成立**。这是刻意的取舍：宁可违反严格语义，也不让请求卡死。业务方法可能跑更久时应当调大 `LocalSingleFlight` 的超时值。

---

## 六、failOpen

```java
private <T> T guard(CacheStrategy strategy, Supplier<T> action, T fallback) {
    try {
        return action.get();
    } catch (RuntimeException e) {
        if (failClose(strategy)) {
            throw e;
        }
        log.warn("[central]-lookup-failOpen namespace={} reason={}", strategy.namespace(), e.toString());
        return fallback;
    }
}
```

**降级语义**：中央不可用时当作未命中，让上层去回源。缓存挂了不该让业务跟着挂。

**降级的边界**：

- 读 → 当未命中
- 写 → 返回 `0`（不产生版本），上层不更新本地
- 删 → 忽略
- 清空 → 忽略

**默认开启**（`CacheStrategyProperty` 里 `failOpen = true`）。

---

## 七、批量能力

只对**版本**和**热度**提供批量，数据值没有批量读：

```java
Map<String, Long> readVersions(String revisionKey, Set<String> fields);
Map<String, Long> readHotKeyCounts(String hotKeyPrefix, long windowSeconds, Set<String> fields);
```

这是刻意的取舍：批量读数据值需要调用方按类型反序列化，而缓存里的值类型不固定；而批量读版本用于对账，是最高频的批量场景，值得为它做专门通道。

---

## 八、批量操作与 Cluster

`clearByPrefix` 用单连接 `SCAN + UNLINK`：

```java
client.clearByPrefix(LAYOUT.dataKeyPrefix(namespace));
```

前缀以冒号结尾，`SCAN MATCH prefix*` 会命中该 namespace 下的全部三类 key。

**Cluster 下这是 best-effort**：单连接只能扫到其中一个分片。要彻底清空多分片环境需要逐节点扫，目前未实现。
