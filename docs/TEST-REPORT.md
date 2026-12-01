# 测试报告

> 生成时间：2026-11-30 · 环境：JDK 21.0.10 (Amazon Corretto) · Maven 3.9 · Redis 8.0.2 (127.0.0.1:6379)

---

## 一、总体结果

```text
mvn clean test  →  BUILD SUCCESS
10 个模块 · 26 个测试类 · 132 个用例 · 0 失败 0 错误 0 跳过
```

| 模块 | 用例数 | 说明 |
|---|---:|---|
| `cache4j-core` | 25 | 策略模型、key 编码、Lookup 三态、请求合并 |
| `cache4j-local` | 38 | 有界容器、草图、窗口、本地实现、版本重建 |
| `cache4j-local-caffeine` | 14 | Caffeine 容器、版本可达性 |
| `cache4j-central` | 17 | key 布局、TTL 计算 |
| `cache4j-spring` | 16 | Spring Cache 语义映射、负副本哨兵 |
| `cache4j-spring-starter-caffeine-redis` | 36 | 完整装配、对账、热点、条件写、单飞 |
| `cache4j-spring-starter-caffeine-redis-test` | 11 | **真实 Redis** 集成 |

---

## 二、按能力维度的覆盖

### 版本机制

| 验证点 | 用例 | 模块 |
|---|---|---|
| 版本随写入递增 | `RealRedisIntegrationTest.successiveWritesProduceIncreasingRevision` | starter-test |
| 条件写不动版本 | `RealRedisIntegrationTest.writeIfAbsentIsAtomicOnRealRedis` | starter-test |
| 本地版本表与副本一致 | `PutWithRevisionTest.staticWritesVersionTableAndCopy` | local |
| 版本变 → 副本作废 | `StrategyVersionRebuildTest.versionChangeDropsAllLocalCopies` | local |
| 版本不变 → 副本保留 | `StrategyVersionRebuildTest.sameVersionKeepsStorage` | local |
| 每条读路径都能感知版本变更 | `StrategyVersionReachTest` × 3 | local-caffeine |

### 请求合并（击穿防护）

| 验证点 | 用例 |
|---|---|
| 16 并发同一 key → 只回源 1 次 | `CentralSingleFlightTest.concurrentGetLoadsOnce` |
| 不同 key 不互相阻塞 | `CentralSingleFlightTest.differentKeysLoadIndependently` |
| 已命中不回源 | `CentralSingleFlightTest.hitSkipsLoader` |
| 异常广播给所有等待者、且不缓存 | `LocalSingleFlightTest.failureIsBroadcastAndNotCached` |
| 等待超时降级为自己加载 | `LocalSingleFlightTest.waitTimeoutFallsBackToOwnLoad` |
| 空结果与"没结果"可区分 | `LocalSingleFlightTest.emptyResultIsDistinct` |

### 条件写

| 验证点 | 用例 |
|---|---|
| 首次写成功、返回 Miss | `PutIfAbsentTest.firstWriteSucceeds` |
| 已存在 → 返回旧值、不写 | `PutIfAbsentTest.existingIsReturnedWithoutWriting` |
| 连续两次只写一次 | `PutIfAbsentTest.secondCallSeesFirstWrite` |
| **真实 Redis**：旧值与版本都正确 | `RealRedisIntegrationTest.writeIfAbsentIsAtomicOnRealRedis` |
| 负副本不参与条件写 | `RealRedisIntegrationTest.writeIfAbsentIgnoresNullValue` |

### 版本对账

| 验证点 | 用例 |
|---|---|
| 对账后副本仍命中（版本未变） | `ReconcileTest.freshCopySurvivesReconcile` |
| 中央删除 → 本地副本被清 | `ReconcileTest` |
| 首访只设点、不做 I/O | `ReconcileTest` |

### 热点判定

| 验证点 | 用例 |
|---|---|
| 冷 key 不占本地 | `DynamicHotKeyTest.coldKeyIsMissAndNotStored` |
| 升热后回填本地 | `DynamicHotKeyTest.hotKeyIsAdmittedAndBackfilled` |
| 写路径不产生读频次 | `PutWithRevisionTest.dynamicColdKeySkipsLocalWrite` |
| 已热 key 写版本表 | `PutWithRevisionTest.dynamicHotKeyWritesLocal` |
| CMS 草图行为 | `FrequencySketchTest` × 5 |
| 滑动窗口行为 | `HotWindowTest` × 6 |

### 防穿透（负副本）

| 验证点 | 用例 |
|---|---|
| 负副本往返成功 | `RealRedisIntegrationTest` |
| `NegativeSentinel4j` 三个必要条件 | `NegativeSentinel4jTest` × 5 |
| 负副本参与 Spring Cache 语义 | `Cache4jCacheTest` |

### 策略层

| 验证点 | 用例 |
|---|---|
| 快照冻结当前值 | `CacheStrategyTest` × 10 |
| 双形态转换 | `CacheStrategyTest` |
| TTL 计算与抖动 | `CentralTtl4jTest` × 6 |
| key 布局（含 hash tag） | `CentralKeyLayout4jTest` × 11 |

### 有界容器

| 验证点 | 用例 |
|---|---|
| LRU / FIFO 淘汰 | `BoundedMap4jTest` × 10 |
| 容量上限、淘汰计数 | `BoundedMap4jTest` |
| 集合的 LRU 语义（`contains` vs `peek`） | `BoundedSet4jTest` × 8 |

---

## 三、真实 Redis 集成测试

`cache4j-spring-starter-caffeine-redis-test` 的 11 个用例跑在**真实 Redis 8.0.2** 上，覆盖 Lua 脚本的实际行为——这是纯单元测试覆盖不到的部分（脚本语法错、返回码形状不符都只在运行时暴露）。

| 用例 | 验证内容 |
|---|---|
| `successiveWritesProduceIncreasingRevision` | 版本单调递增 |
| `writeIfAbsentIsAtomicOnRealRedis` | 条件写的原子性与版本不动 |
| `writeIfAbsentIgnoresNullValue` | 负副本不参与条件写 |
| 负副本往返 | 哨兵对象的序列化/反序列化 |
| 批量版本读取 | `HMGET` 结果形状 |
| 删除后版本字段同步消失 | `DEL` + `HDEL` 的原子性 |
| 清空前缀 | `SCAN + UNLINK` |
| 热度累加与读取 | 窗口切分由中央时钟决定 |
| 服务端时间 | `redis.call('TIME')` |
| 健康检查 | `PING` |

**环境要求**：Redis 可达，否则这些用例被 `Assumptions.assumeTrue` 跳过（不算失败）。连接参数可用 `-Dcache4j.test.redis.host` / `port` / `password` 覆盖。

---

## 四、并发相关的验证

这部分是缓存库最容易出错的地方，单独列出：

| 场景 | 验证方式 | 结论 |
|---|---|---|
| 16 线程并发同一 key | `CentralSingleFlightTest` | 回源 1 次 |
| 8 线程并发不同 key | 同上 | 各回源 1 次，不合并 |
| 抢占者失败 | `LocalSingleFlightTest` | 8 个等待者收到同一异常，只尝试 1 次 |
| 等待超时 | 同上 | 150ms 超时后立刻降级，不被 2s 的抢占者拖住 |
| 策略版本变更时的并发 | `StrategyVersionRebuildTest` | 双检保证只重建一次 |

---

## 五、未覆盖的部分

诚实列出没有自动化验证的地方：

| 项 | 原因 |
|---|---|
| **Redis Cluster** | 本地只有 standalone；hash tag 的布局按 Cluster 规则设计，但未在集群上验证 |
| **TLS（`rediss://`）** | 同上 |
| **长时间运行的内存增长** | 需要压测环境；有界容器保证了上限，但真实驻留未测 |
| **跨节点一致性** | 需要多进程环境；版本机制的逻辑已单测，但没有多节点实测 |
| **`sync = true` 超过 3 秒的场景** | 逻辑上会降级重复执行，但没有针对性用例 |
| **Caffeine 的 `expireAfterRead` 行为** | 用 Caffeine 默认的写入过期，未启用读续期 |

---

## 六、测试环境的已知约定

| 项 | 值 |
|---|---|
| 本地 Maven 仓库 | `~/.m2` 只读，需 `-Dmaven.repo.local=<可写目录>` |
| 兄弟模块构建 | 不能 `-pl <module>` 单独构建，要 `-pl <module> -am` 或根目录整体构建 |
| CGLIB 代理 | 被 `@Bean` 代理的实例**不走构造器**，实例字段是 `null` —— 测试里的计数器要放静态位置 |
| `-parameters` | 父 pom 已开启，`@Cacheable(key = "#id")` 这类 SpEL 依赖它 |
