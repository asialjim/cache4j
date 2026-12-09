# cache4j

**两层缓存：本地副本挡在前面，中央缓存作为权威。目的只有一个——减少打到数据源和中央缓存的读请求。**

<p>
  <img alt="Java" src="https://img.shields.io/badge/Java-17%2B-blue">
  <img alt="License" src="https://img.shields.io/badge/License-Apache%202.0-green">
</p>

---

## English TL;DR

`cache4j` is a two-level cache for Java 17+: a **local** copy (Caffeine or an in-memory map) in front of a **central** copy (Redis), built to reduce the reads that reach your data source and your central cache.

**How it differs from a plain two-level cache:**

- **Only hot keys occupy local space.** The `DYNAMIC` policy tracks read frequency (sliding window + CMS sketch, calibrated across nodes) instead of caching everything — so a large keyspace won't blow up your heap.
- **Versioned replicas.** Every write carries a key-level version; when it changes, the local key changes with it, so stale copies stop matching naturally instead of requiring a sweep.
- **Request coalescing.** Concurrent misses on the same key trigger exactly one source load; the others reuse its result.
- **Also:** negative replicas (penetration), TTL jitter (avalanche), atomic `putIfAbsent`, runtime-adjustable policies without redeploying.

```xml
<dependency>
    <groupId>com.asialjim.cache4j</groupId>
    <artifactId>cache4j-spring-starter-caffeine-redis</artifactId>
    <version>1.0.0</version>
</dependency>
```

```java
@Cacheable(cacheNames = "user:detail", key = "#id")
public User find(Long id) { ... }
```

> ⚠️ **The rest of this document, all Javadoc, and every log message are in Chinese.** If that's a blocker, this library probably isn't a good fit yet — a full English translation isn't planned until there's real demand.

---

## 它解决什么问题

缓存系统里最贵的不是"读缓存"，是**回源**。

一个热点 key 失效的瞬间，如果有 100 个并发请求，那就是 100 次数据库查询；如果缓存部署在 10 个节点上，就是 1000 次。中央缓存能挡住一部分，但它自己也承受着全部请求。

`cache4j` 的三层思路：

```text
        读请求
          │
          ▼
   ┌─────────────┐   命中 → 纳秒级返回，不碰网络
   │  本地缓存    │   （Caffeine / 内存 Map）
   └──────┬──────┘
          │ 未命中
          ▼
   ┌─────────────┐   命中 → 一次 Redis 往返
   │  中央缓存    │   （跨节点共享，带版本）
   └──────┬──────┘
          │ 未命中 / 数据源
          ▼
     ┌─────────┐
     │ 数据源   │  ← 请求合并：同一 key 只有 1 个线程真正来这里
     └─────────┘
```

关键设计：**只有真正热的 key 才占用本地空间**（DYNAMIC 策略），这样本地缓存不会因为 key 基数大而爆掉，又能把绝大多数重复读挡在中央缓存之前。

---

## 核心特性

| 特性 | 说明 | 对应问题 |
|---|---|---|
| **三种本地策略** | `NONE` 不存 / `STATIC` 全量存 / `DYNAMIC` 只存热点 | 本地容量与命中率的平衡 |
| **按读频次判热** | 滑动窗口 + CMS 草图，多节点经中央汇总校准 | 只有热点才配占本地 |
| **版本化副本** | key 级版本，版本变了副本自然不命中 | 多节点数据一致性 |
| **批量对账** | 按 namespace 分批核对版本，只取版本不取数据 | 本地副本过期而不自知 |
| **请求合并（单飞）** | 同一 key 并发回源只执行一次，等待者复用结果 | 缓存击穿 |
| **负副本** | "确认不存在"也留短命标记 | 缓存穿透 |
| **TTL 抖动** | 中央 TTL 加随机偏移 | 缓存雪崩 |
| **原子条件写** | 判定与写入在存储侧一次完成 | `putIfAbsent` 的并发正确性 |
| **策略运行期生效** | 策略存库，改配置不用发版 | 线上调优 |
| **failOpen 降级** | 中央不可用时按未命中处理 | 缓存故障不拖垮业务 |

**和 Caffeine、Spring Cache、hotkey 中间件分别是什么关系？** 三者分属不同层，不是同层竞品——详见 [COMPARISON.md](docs/COMPARISON.md)。一句话：

| 如果你…… | 用 |
|---|---|
| 只要进程内缓存，单节点 | Caffeine |
| 要分布式缓存，能接受单层 | Spring 的 `RedisCache` |
| 要两层 + 跨节点热点 + 版本一致，且用 Java/Spring | **`cache4j`** |
| 技术栈混杂，或需要秒级热点识别 | 独立 hotkey 中间件 |

---

## 快速开始

### Spring Boot

```xml
<dependency>
    <groupId>com.asialjim.cache4j</groupId>
    <artifactId>cache4j-spring-starter-caffeine-redis</artifactId>
    <version>1.0.0</version>
</dependency>
```

声明缓存块：

```java
public enum UserCache implements CacheBlock {

    /** 用户详情：访问分布极不均匀，只有热点该进本地。 */
    USER_DETAIL("user:detail", "用户详情", LocalStrategy.DYNAMIC),

    /** 字典项：全量缓存，每条都会被访问。 */
    DICT_ITEM("dict:item", "字典项", LocalStrategy.STATIC),

    /** 风控名单：一致性要求高，不吃本地副本。 */
    RISK_LIST("risk:list", "风控名单", LocalStrategy.NONE);

    private final String namespace;
    private final String description;
    private final LocalStrategy localStrategy;

    // 构造器与 getter 略
}
```

开一个配置类：

```java
@Configuration
@EnableCache4j      // 开启Cache4j
@Cache4jNamespacePackage("com.example.cache") // 扫描所有 实现 CacheBlock 的枚举，并分别注册成缓存块 
public class CacheConfig {
}
```

然后就是用 Spring 原生的注解：

```java
@Service
public class UserService {

    @Cacheable(cacheNames = "user:detail", key = "#id")
    public User find(Long id) { 
        // ...
    }

    @CachePut(cacheNames = "user:detail", key = "#id")
    public User update(Long id, User user) { 
        // ...
    }

    @CacheEvict(cacheNames = "user:detail", key = "#id")
    public void evict(Long id) {
        // ...
    }

    /** 不给 key 就是清空整个 namespace —— 等价于 DELETE FROM table 不带 WHERE。 */
    @CacheEvict(cacheNames = "user:detail", allEntries = true)
    public void evictAll() {
        // ...
    }
}
```

`@Cacheable(sync = true)` 也支持——回源路径走请求合并，同一 key 只有一个线程执行方法体。

### 不使用 Spring

```java
public void test() {
    Cache4j<String, User> cache = new Cache4jImpl<>(
            strategy,                       // CacheStrategy
            StringKeyEncoder.INSTANCE,
            staticLocalProvider,            // StaticLocalCache4j.Provider
            dynamicLocalProvider,           // DynamicLocalCache4j.Provider
            centralProvider);               // CentralCache4j.Provider

    Lookup<User> hit = cache.lookup("1001");
    Lookup<User> loaded = cache.get("1001", () -> userDao.find(1001L));
    cache.put("1001", user);
    cache.putIfAbsent("1002", newUser);     // 原子条件写
    cache.evict("1001");
}
```

`Lookup` 是三态（`Hit` / `Negative` / `Miss`）且带版本号，取裸值用 `lookup.optional().orElse(null)`。

API 细节见 [ARCHITECTURE.md](docs/ARCHITECTURE.md)。

---

## 模块

```text
cache4j-core                    门面、SPI、策略模型、Lookup、请求合并
├── cache4j-local               本地层骨架：版本对账、热点判定、有界容器
│   └── cache4j-local-caffeine  本地层实现：Caffeine / 内存 Map
├── cache4j-central             中央层骨架：版本读写、条件写、failOpen
│   └── cache4j-central-redis   中央层实现：Redis（Lua 脚本）
├── cache4j-spring              Spring Cache 适配
│   └── cache4j-spring-redis    Spring Data Redis 适配
└── cache4j-spring-starter-caffeine-redis     一键装配：Caffeine + Redis
    └── cache4j-spring-starter-caffeine-redis-test    真实 Redis 集成测试
```

依赖方向严格向下，`cache4j-core` 没有任何运行时第三方依赖（只有 `provided` 的 SLF4J）。

---

## 配置

策略有两个来源，**叠加**使用：

1. **代码里的 `CacheBlock` 枚举** —— 声明"有哪些缓存、默认用什么策略"
2. **策略仓库（如数据库表）** —— 存"具体的调优参数"

仓库里**有**该 namespace 就用仓库的，**没有**就回落到枚举的声明值。所以新增缓存先写枚举，再按需往仓库补参数。

主要参数（默认值来自 `CacheBlockTranslator`）：

| 参数 | 默认 | 含义 |
|---|---|---|
| `localStrategy` | `DYNAMIC` | 本地策略 |
| `localMaxSize` | 10000 | 本地条目上限 |
| `localTtl` | 120 秒 | 本地副本寿命 |
| `centralTtl` | 7200 秒 | 中央副本寿命 |
| `centralNullTtl` | 300 秒 | 中央负副本寿命 |
| `hotThresholdQps` | 50 | 升热阈值 |
| `coolQps` | 15 | 降温阈值 |
| `hotWindow` | 30 秒 | 热度统计窗口 |
| `maxHotKeys` | 200 | 热 key 上限 |
| `versionCheckInterval` | 30 秒 | 对账间隔 |
| `centralTtlJitter` | 0.01 | TTL 抖动比例（防雪崩） |
| `failOpen` | true | 中央不可用时降级 |

> ⚠️ **改策略必须递增 `version`**。本地缓存的容量与 TTL 是容器创建时定死的，只有 `version` 变化才会触发存储重建。只改参数不动 `version`，配置不会生效，而且不会有任何报错。

详见 [STRATEGY.md](docs/STRATEGY.md)。

---

## 已知限制

| 限制 | 说明 |
|---|---|
| **改配置最多 5 分钟生效** | 策略读取走 `_stg_` 自举缓存，本地 TTL 5 分钟 |
| **Cluster 的 `clear` 是 best-effort** | 用单连接 `SCAN + UNLINK`，多分片下只能扫到部分槽 |
| **单飞等待超时 3 秒** | 超过后等待者降级为自己回源，`@Cacheable(sync=true)` 的"最多一次"在此时不再成立 |
| **没有内存版中央缓存** | 单机或测试环境需要真实 Redis |
| **无指标出口** | 目前只有日志；命中率、回源率需要自己从日志统计 |
| **单机无跨节点同步** | 版本机制保证最终一致，不保证实时 |

---

## 文档

| 文档 | 内容 |
|---|---|
| [ARCHITECTURE.md](docs/ARCHITECTURE.md) | 分层结构、模块依赖、一次读写的完整数据流 |
| [LOCAL.md](docs/LOCAL.md) | 本地缓存：三策略差异、版本对账、热点判定、容器实现 |
| [CENTRAL.md](docs/CENTRAL.md) | 中央缓存：key 布局、版本机制、Lua 脚本、条件写、请求合并 |
| [STRATEGY.md](docs/STRATEGY.md) | 策略模型：双形态、快照、声明与仓库、版本变更与重建 |
| [SPRING.md](docs/SPRING.md) | Spring 集成：自动装配、注解映射、`sync=true` 语义 |
| [COMPARISON.md](docs/COMPARISON.md) | 与 Caffeine / Spring Cache / hotkey 方案的异同与选型建议 |
| [TEST-REPORT.md](docs/TEST-REPORT.md) | 测试范围与实测结果 |

可运行示例已迁到 [demo4j](../demo4j/cache4j-demo/cache4j-spring-starter-caffeine-redis-demo/README.md)——示例依赖 MySQL / Redis / MyBatis，和库本身的生命周期无关，分开更好维护。

---

## 构建

```bash
mvn clean test
```

需要 JDK 17+。真实 Redis 集成测试会在 Redis 不可达时自动跳过，可用 `-Dcache4j.test.redis.host` / `port` / `password` 覆盖连接参数。

---

## License

[Apache License 2.0](LICENSE)
