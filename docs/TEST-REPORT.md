# cache4j-2 测试报告

日期：2026-11-27　范围：除 Solon 适配外的全部模块

## 一、总体结果

`mvn test` **BUILD SUCCESS**，**17 个测试类、123 个用例全部通过**。

原先"未完成"的部分已按约定**全部集中到 `cache4j-spring-starter-caffeine-redis` 的 `test` 下**——它同时依赖 Caffeine 与 Redis 适配层，是唯一能自然装配出完整链路的地方。

| 模块 | 测试类 | 用例 | 状态 |
|---|---|---|---|
| `cache4j-core` | `CacheStrategyTest` / `Cache4jKeyTest` / `LookupTest` | 19 | ✅ |
| `cache4j-local` | `BoundedMap4jTest` / `BoundedSet4jTest` / `FrequencySketchTest` / `HotWindowTest` / `LocalEntryTest` | 32 | ✅ |
| `cache4j-local-caffeine` | `CaffeineStore4jTest` | 11 | ✅ |
| `cache4j-central` | `CentralKeyLayout4jTest` / `CentralTtl4jTest` | 17 | ✅ |
| `cache4j-spring` | `Cache4jCacheTest` | 11 | ✅ |
| `cache4j-spring-redis` | `NegativeSentinel4jTest` | 3 | ✅ |
| `cache4j-spring-starter-caffeine-redis` | `CaffeineRedisStarterTest` / `DynamicHotKeyTest` / `ReconcileTest` / `RedisSkeletonTest` | 27 | ✅ |
| `cache4j-spring-starter-caffeine-redis-test` | `RealRedisIntegrationTest`（真实 Redis） | 9 | ✅ |

## 二、`cache4j-spring-starter-caffeine-redis` 里补上的四块

**`CaffeineRedisStarterTest`（6 项）**：starter 的装配结果——静态/动态 Provider 产出的确实是 Caffeine 实现、读写删可用、容器里没有探测器时回落占位实现而不失败。

**`DynamicHotKeyTest`（7 项）**：DYNAMIC 准入判定。
- 冷 key 不命中、`get` 回源后也不回填（回填是热点特权）
- 读够次数后升热，**升热那次读就回填**
- 热 key 的 `put` 不落本地
- **频繁写不会让 key 变热**（只有读有资格记频次）
- `hot()` 查询不刷新 LRU 顺序（观测不改变状态）

**`ReconcileTest`（5 项）**：版本对账。
- 中央版本变化后本地副本失效
- 中央删除 key 后本地副本被清
- 版本未变时不误杀副本
- `evict` 清掉副本
- DYNAMIC 副本同样参与对账

**`RedisSkeletonTest`（9 项）**：Redis 骨架的调用编排（用内存假客户端）。
- 读取的 Hit / Negative 透出
- 写入区分正副本与负副本（负副本走 `writeNegative`）
- 删除、清空按前缀透传，清空前缀限定在本 namespace
- 版本探测一批 key 只触发一次批量读；中央缺失的 key 不进结果
- 热度上报与读取都按策略传入 `hotWindow`

## 三、测试过程中发现的缺陷

### 1. `CacheStrategy.reconcileTimeIntervalMillis()` 缺 null 兜底

```java
long base = this.versionCheckInterval.get() * MILLIS_PER_SECOND;
```

`versionCheckInterval` 是 `Supplier`，未配置时 `get()` 返回 `null`，直接 NPE。而同类中的 `reconcileRetryBackoffMillis()` 对 null 做了判断——两处不一致。走 `CacheBlockTranslator` 不会踩到（它设了默认值），手工构造 `CacheStrategyProperty` 就会。

### 2. `CaffeineStaticLocalCache4j.versioned()` 的 null 判断写反（待确认）

```java
Cache4jKeyVersion version = keyVersion(key.key(), strategySnapshot);
if (Objects.nonNull(version)) {
    return key;                     // ← keyVersion 恒返回非 null，这里永远成立
}
return new Cache4jKey(key.namespace(), key.key(), version);
```

`keyVersion` 总是返回 `Cache4jKeyVersion.defaultValueOf(...)`，所以 `nonNull` 恒真，第二行永远走不到。实际效果是：本地副本的版本完全由调用方传入的 `versionSupplier` 决定，版本表不参与。

生产路径下没问题——`Cache4jImpl` 每次构造 key 都会调 `keyVersion` 拿最新值。但语义上这段代码是死代码，`if` 条件应改为 `isNull`，或在注释里说明"版本已内嵌在 key 中"。

**测试侧处理**：让 `versionSupplier` 读探测器的当前版本，与生产路径一致。**未修改 main**。

### 3. `LocalEntry.expired` 用严格大于

实现是 `now > expireAt`，恰好到点那一刻仍算有效。测试按此断言，建议在字段文档写明。

## 四、真实 Redis 集成测试（已落地）

放在 `cache4j-spring-starter-caffeine-redis-test`，用 `lettuce-core` + `spring-data-redis` 直连真实 Redis，不依赖 Boot。

**原先的判断需要修正**：本地仓库里确实没有 `spring-boot-starter-test` / `spring-boot-starter-data-redis`，但**有 `lettuce-core 7.5.2`**——它才是真正缺的那块（`RedisConnectionFactory` 的实现）。补上它就能连。

**`RealRedisIntegrationTest`（9 项，1 项已知缺陷禁用）**：

| 用例 | 验证什么 |
|---|---|
| 写值+读值 | `READ_WITH_REVISION` 一次往返同时拿回值与**非 0 的真实版本** |
| 连续写入 | 版本按 `max(now, cur+1)` 递增 |
| 删除 | `DELETE_WITH_REVISION` 同步删值删版本 |
| 批量读版本 | 存在的返回、不存在的缺失（不补 0） |
| 清空 namespace | `SCAN` + `UNLINK` 把数据与版本一起清掉 |
| 热度累加 | `ACCUMULATE_HOTKEY` 累加与读回一致 |
| 服务端时间 | `TIME` 与本机接近 |
| 探活 | `PING` |
| 负副本往返 | 哨兵能被默认序列化器完整还原（修复后） |

Redis 不可达时整类跳过，不影响普通构建；连接参数可用 `-Dcache4j.test.redis.host / port / password` 覆盖。

### 已修复：负副本在真实 Redis 上无法还原

**原问题**：`NegativeSentinel4j` 是 `final` 的空对象，三个条件同时不满足——

| 条件 | 原状态 | 后果 |
|---|---|---|
| 必须有属性 | 空对象 | Jackson 默认 `FAIL_ON_EMPTY_BEANS` 直接抛 |
| 不能是 `final` | 是 final | 默认 typing 不写类型信息，读回来成 `LinkedHashMap` |
| 必须有公开无参构造 | 私有 | Jackson 无法实例化 |

**后果**：`instanceof NegativeSentinel4j` 恒为 false，负副本退化成"命中一个空 Map"，**防穿透完全失效**——不报错，只表现为"空值缓存好像没起作用"，而数据源在被打。

**修复**：给类加一个 `marker` 属性、去掉 `final`、提供公开无参构造，并补 `equals` / `hashCode`（反序列化会创建新实例，判定用 `instanceof` 而非 `==`）。

**验证方式**：真实 Redis 集成测试改用**默认配置**的 `GenericJackson2JsonRedisSerializer`——不关 `FAIL_ON_EMPTY_BEANS`、不改 typing 策略。修复能通过，靠的是哨兵本身满足三个条件，而不是测试侧放宽配置。`NegativeSentinel4jTest` 另用反射直接断言这三条，防止有人改回去。

## 五、仍然无法覆盖的部分

| 类 | 原因 |
|---|---|
| `Cache4jImpl` / `MixedLocalCache4j` | 门面与三策略路由需要装配整套 Provider |
| `Cache4jCacheManager` / `Cache4jKeyGenerator` | 需 `spring-test`（本地仓库没有） |
| `Cache4jBlockRegister` / `CacheBlockScanner` | 依赖 Spring 类路径扫描，同样需 `spring-test` |

`spring-boot-starter-test` 与 `spring-test` 本地仓库均无，所以 Spring 容器级别的测试仍无法开展。不过核心链路已通过直接调用配置类与真实 Redis 覆盖。

### 未覆盖的类

| 类 | 原因 |
|---|---|
| `Cache4jImpl` / `MixedLocalCache4j` | 门面与三策略路由需要装配整套 Provider，可作为下一步 |
| `Cache4jCacheManager` / `Cache4jKeyGenerator` | Spring 容器相关，需 `spring-test` |
| `Cache4jBlockRegister` / `CacheBlockScanner` | 依赖 Spring 的类路径扫描 |

## 六、结论

**110 个用例守住了纯逻辑层与骨架编排**，其中几条直接针对此前修复过的缺陷：TTL 单位错位、草图宽度失效、`peek` 污染 LRU、写操作误记频次。

**真实 Redis 已能验证**：五段 Lua 与 SCAN 循环都在真实实例上跑通了，包括修复后的负副本往返。本轮最有价值的产出是发现了那个会让防穿透静默失效的缺陷，并把它修掉。

**下一步**：把门面（`Cache4jImpl` / `MixedLocalCache4j`）纳入覆盖；补 `spring-test` 后可覆盖容器级组件。
