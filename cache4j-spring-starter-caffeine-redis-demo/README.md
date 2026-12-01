# 可运行示例

一个能直接跑起来的演示：**Spring Boot + Caffeine（本地）+ Redis（中央）+ MyBatis-Flex（数据源）**。

它要回答一个问题：**同一套业务写法，换一个策略声明，缓存行为会差多少？**

---

## 快速开始

### 1. 准备环境

```bash
# Redis（默认 127.0.0.1:6379）
redis-cli ping

# MySQL（默认 localhost:3306/test，账号 test/password）
mysql -h127.0.0.1 -utest -ppassword -e "SELECT 1"
```

表会在首次启动时自动创建（`src/main/resources/db/schema.sql`），包括三张业务表和一张策略表。

### 2. 打包运行

```bash
mvn -pl cache4j-spring-starter-caffeine-redis-demo -am package -DskipTests
java -jar cache4j-spring-starter-caffeine-redis-demo/target/*.jar
```

### 3. 造数据

```bash
curl -X POST "http://localhost:8080/demo/seed?size=3"
curl -X POST "http://localhost:8080/demo/reset"      # 重置回源计数，便于分段观察
```

---

## 三种策略的实测差异

每个查询接口都返回两个观测值：

- `costMicros` —— 本次请求耗时（微秒）
- `dbQueryCount` —— **累计**回源次数（分段观察前先 `/demo/reset`）

### STATIC：本地全量缓存

```bash
curl "http://localhost:8080/demo/static/1"
```

```text
第 1 次：1178513 us · dbQuery=1     ← 回源 + 写中央 + 写本地
第 2 次：  79306 us · dbQuery=1
第 3 次：   2038 us · dbQuery=1     ← 纯本地命中，连中央都不碰
```

**1.18 秒 → 2 毫秒，回源次数不再增长。**

### DYNAMIC：只有热点进本地

冷 key（新访问的）：

```text
第 1 次： 48852 us · dbQuery=1
第 2 次： 13388 us · dbQuery=1
第 3 次：  7178 us · dbQuery=1      ← 打中央，2~7 毫秒
```

推过升热门槛（默认 50 QPS × 30 秒 = 1500 次）：

```bash
seq 1 1600 | xargs -P 10 -I{} curl -s -o /dev/null "http://localhost:8080/demo/dynamic/1"
curl "http://localhost:8080/demo/dynamic/1"
```

```text
升热后：   1827 us · dbQuery=0      ← 纯本地，一次数据库都没碰
```

**这是整套设计的核心价值：把热点流量挡在中央缓存之前。**

### NONE：本地不缓存

```text
第 1 次： 47074 us · dbQuery=1
第 2 次：  9728 us · dbQuery=1
第 3 次：  3651 us · dbQuery=1      ← 每次都打中央
```

看起来和 DYNAMIC 的冷 key 差不多——差别在**它永远不会变快**。它的价值是**降级开关**：某个 namespace 出问题时切成 NONE，各节点立刻停用本地副本，全部回落中央。

### 横向对比

| 策略 | 稳态耗时 | 稳态回源 | 本地是否存 |
|---|---:|---:|---|
| STATIC | ~2 ms | 0（首次后） | 全量 |
| DYNAMIC（冷） | 2~7 ms | 0（首次后） | 否 |
| DYNAMIC（热） | **~1.8 ms** | 0 | 是 |
| NONE | 2~4 ms | 0（首次后） | 否 |

DYNAMIC 与 NONE 的差别不在"冷的时候"，而在"热起来之后"。

---

## 写操作

```bash
# 写穿：更新数据库 + 中央缓存 + 本地副本（按策略）
curl -X PUT "http://localhost:8080/demo/static/1?name=renamed&payload=p2"

# 单条失效
curl -X DELETE "http://localhost:8080/demo/dynamic/1"

# 清空整个 namespace（等价于 DELETE FROM table，不带 WHERE）
curl -X DELETE "http://localhost:8080/demo/static/all"
```

---

## 查看当前生效的策略

```bash
curl "http://localhost:8080/demo/strategy/demo:dynamic"
```

```json
{
  "namespace": "demo:dynamic",
  "localStrategy": "DYNAMIC",
  "localMaxSize": "10000",
  "localTtlSeconds": "120",
  "centralTtlSeconds": "7200",
  "hotThresholdQps": "50",
  "coolQps": "15",
  "hotWindowSeconds": "30"
}
```

排查"我改了配置怎么没效果"时，第一步就看这个——它如实告诉你**此刻**用的是哪份策略。时长字段一律以**秒**呈现，不做单位转换。

---

## 策略存库

枚举声明适合"策略跟着代码走"，但有一类调整不该等发版：调升热阈值、临时关掉本地缓存、压一压新 namespace 的容量。这些交给数据库。

`DatabaseCacheStrategyDataSource` 实现了 `CacheStrategyDataSource`：

- 库里**有**该 namespace → 用库里的
- 库里**没有** → 回落到 `CacheBlockTranslator` 的默认翻译（即枚举声明的结果）

两者是叠加关系，不是替代。

### ⚠️ 改库之后必须递增 `version`

```sql
UPDATE cache_strategy
SET hot_threshold_qps = 5,
    version = version + 1        -- ← 不能省
WHERE namespace = 'demo:dynamic';
```

本地缓存的容量与 TTL 是容器创建时定死的，只有 `version` 变化才会触发存储重建。只改参数不动 `version`，配置不会生效，而且不会有任何报错。

改完之后还要等 `_stg_` 自举缓存过期（**最多 5 分钟**），或者直接重启。

---

## 代码结构

| 文件 | 作用 |
|---|---|
| `Cache4jApplication` | Boot 启动类 |
| `config/DemoCacheBlock` | **缓存声明**——三种策略各一个 namespace |
| `config/Cache4jDemoConfiguration` | 引入 cache4j、声明扫描包、注册策略数据源、配 Redis 序列化 |
| `service/DemoService` | 业务写法——三个查询只差 `cacheNames` |
| `web/WebController` | 演示接口，返回耗时与回源次数 |
| `po/CacheStrategyEntity` + `mapping/CacheStrategyConverter` | 策略持久化与 MapStruct 映射 |
| `strategy/DatabaseCacheStrategyDataSource` | 从 MySQL 读策略 |
| `db/schema.sql` | 建表脚本（首次启动自动执行） |

---

## 四处容易踩的地方

### ① 策略名必须来自 `DemoCacheBlock`

`@Cacheable(cacheNames = "...")` 里的名字如果拼错，默认数据源会用一个默认策略顶上——缓存**照样能跑**，只是策略不是你声明的那份，而且**没有任何提示**。

### ② Redis 序列化必须写入类型信息

```java
GenericJacksonJsonRedisSerializer.builder().enableUnsafeDefaultTyping().build()
```

这一行不能省：

- 不写类型信息 → 读回来是 `LinkedHashMap`，`@Cacheable` 转型抛 `ClassCastException`
- 同时负副本的哨兵对象也还原不成原类型 → **防穿透静默失效**

### ③ 计数器必须是 `static`

`DemoService.queryCount` 用静态字段：

```java
private static final AtomicInteger QUERY_COUNT = new AtomicInteger();
```

Spring 用 CGLIB 代理带 `@Cacheable` 的类时**不调用构造器**，代理对象上的实例字段是 `null`。写成实例字段的话计数器会安静地失效——接口一直返回 0，看起来像"从没回源"。

### ④ 策略字段一对一，用 MapStruct 映射

`CacheStrategyEntity` 与 `CacheStrategyProperty` 的 36 个字段**名字和类型完全一致**，映射由 MapStruct 零配置完成。

配置了 `unmappedTargetPolicy = ERROR`：只要 `CacheStrategyProperty` 加了字段而 `CacheStrategyEntity` 没跟上，**编译直接失败**。手写转换时，漏掉的后果是"这个参数改了不生效"，没有任何报错。

另一个收益是**不会出现单位错配**：两边所有时长字段的单位都是秒，映射层里没有换算空间。

---

## 日志格式

`logback-spring.xml` 把 pattern 收成了 `%level %msg%n`——只留级别和内容：

```text
INFO Tomcat initialized with port 8080 (http)
DEBUG [Redis中央缓存]-读RAW-未命中 ns=demo:static key=C4J-L1:demo:static:1:0
DEBUG [版本对账]-首次设点-ns=demo:static 本周期内不对账
```

级别由 `application.yaml` 的 `logging.level.*` 控制，两处不冲突。

---

## 与生产用法的差别

本 demo 用 `@Import(Cache4jSpring.class)` 显式引入，因为要能脱离 Boot 的自动装配单独运行。真实项目里这些配置通常由 starter 的 `spring.factories` 自动完成，只需要保证容器里有 `RedisTemplate<String, Object>`。

更多细节见主库文档：[README](../README.md) · [ARCHITECTURE](../docs/ARCHITECTURE.md) · [LOCAL](../docs/LOCAL.md) · [CENTRAL](../docs/CENTRAL.md) · [STRATEGY](../docs/STRATEGY.md) · [SPRING](../docs/SPRING.md)
