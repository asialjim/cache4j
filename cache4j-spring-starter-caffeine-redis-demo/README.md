# cache4j-spring-starter-caffeine-redis-demo

一个可直接运行的演示：**Spring Boot 4 + Caffeine（本地）+ Redis（中央）+ MyBatis-Flex（数据源）**。

目的是用最少的代码展示：**同一套业务写法，换一个策略声明，缓存行为就完全不同。**

## 快速开始

```bash
# 1. 准备 Redis（默认 127.0.0.1:6379）与 MySQL（默认 localhost:3306/test，账号 test/password）
#    表会在首次启动时自动创建（db/schema.sql）

# 2. 打包并运行
mvn -pl cache4j-spring-starter-caffeine-redis-demo -am package -DskipTests
java -jar cache4j-spring-starter-caffeine-redis-demo/target/*.jar
```

## 三种策略的实测对比

先造数据、重置计数：

```bash
curl -X POST "http://localhost:8080/demo/seed?size=3"
curl -X POST "http://localhost:8080/demo/reset"
```

每个接口都会返回 `costMicros`（本次耗时）与 `dbQueryCount`（累计回源次数），多调几次即可看出差异。

### STATIC —— 本地全量缓存

```bash
curl "http://localhost:8080/demo/static/1"    # 首次：1730977 us，dbQuery=1
curl "http://localhost:8080/demo/static/1"    # 再次：41111 us，dbQuery=1
```

**1.7 秒 → 41 毫秒，回源次数不再增长。** 本地直接命中，连中央都不碰。

### DYNAMIC —— 只有热点进本地

```bash
curl "http://localhost:8080/demo/dynamic/2"   # 冷 key：约 2~6 毫秒，走中央
# 并发打到超过升热门槛（默认 50 QPS × 30 秒 = 1500 次）
seq 1 2000 | xargs -P 20 -I{} curl -s -o /dev/null "http://localhost:8080/demo/dynamic/2"
curl "http://localhost:8080/demo/dynamic/2"   # 升热后：约 1 毫秒，dbQuery=0
```

**冷 key 走中央，升热后纯本地。** 这是整套设计最核心的业务价值——把热点流量挡在中央之前。

### NONE —— 本地不缓存

```bash
curl "http://localhost:8080/demo/none/2"      # 每次都约 2~3 毫秒，走中央
```

它的价值是**降级开关**：某个 namespace 出问题时切成 NONE，各节点立刻停用本地副本，全部回落中央。

## 写操作

```bash
# 写穿：更新数据库并刷新缓存
curl -X PUT "http://localhost:8080/demo/static/1?name=renamed&payload=p2"

# 单条失效
curl -X DELETE "http://localhost:8080/demo/dynamic/2"

# 清空整个 namespace（等价于 DELETE FROM table，不带 WHERE）
curl -X DELETE "http://localhost:8080/demo/static/all"
```

## 策略存库（CacheStrategyDataSource）

枚举声明适合"策略跟着代码走"，但有一类调整不该等发版：调升热阈值、临时关掉本地缓存、压一压新 namespace 的容量。这些交给数据库。

`DatabaseCacheStrategyDataSource` 实现了 `CacheStrategyDataSource`：

- 库里**有**该 namespace → 用库里的
- 库里**没有** → 回落到 `CacheBlockTranslator` 的默认翻译（即枚举声明的结果）

两者是叠加关系，不是替代。新增 namespace 时先写枚举，再按需往库里补调优参数。

### 查当前生效的策略

```bash
curl "http://localhost:8080/demo/strategy/demo:dynamic"
```

```json
{"namespace":"demo:dynamic","localStrategy":"DYNAMIC","localMaxSize":"1000",
 "localTtlSeconds":"60","centralTtlSeconds":"3600",
 "hotThresholdQps":"50","coolQps":"5","hotWindowSeconds":"30"}
```

排查"我改了配置怎么没效果"时，第一步看这个。注意**改库后要重启**才生效——`CacheManager` 对每个 namespace 只问一次策略，之后复用同一个 `Cache` 实例。

### 字段一对一 + MapStruct

`CacheStrategyEntity` 与 `CacheStrategyProperty` 的 36 个字段**名字和类型完全一致**，没有裁剪、没有改名。因此映射由 MapStruct 零配置完成（`mapping/CacheStrategyConverter`），一行 `@Mapping` 都不需要。

依赖用的是 `mapstruct-plus-spring-boot-starter`（版本体系 1.5.3）。注意 1.5.x 的正式版本号带 `.Final` 后缀——`annotationProcessorPaths` 里写成 `1.5.3` 会解析不到。

这样做的收益不是省代码，是**把一类静默错误变成编译错误**：

```java
unmappedTargetPolicy = ReportingPolicy.ERROR
```

只要 `CacheStrategyProperty` 加了字段而 `CacheStrategyEntity` 没跟上，编译直接失败：

```text
Unmapped target property: "sketchDepth".
```

手写转换的话，漏掉的后果是"这个参数改了不生效"，而且没有任何报错。

**另一个收益是不会出现单位错配。** 两边所有时长字段的单位都是**秒**，映射层里没有、也不该有任何换算。如果实体叫 `localTtlSeconds`、属性叫 `localTtl`，就必须有人记得乘 1000——这类换算漏掉一次，缓存就会安静地活成 16 个小时。

代价是宽表（38 列）。这是值得的：策略是低频读写的配置表，列多的成本远低于"某个字段没落库、线上调不动"的排查成本。

## 代码结构

| 文件 | 作用 |
|---|---|
| `Cache4jApplication` | Boot 启动类 |
| `DemoCacheBlock` | **缓存声明**——三种策略各一个 namespace |
| `config/Cache4jDemoConfiguration` | 引入 cache4j、声明扫描包、配 Redis 序列化、注册策略数据源 |
| `po/CacheStrategyEntity` + `mapping/CacheStrategyConverter` | 策略持久化与 MapStruct 映射 |
| `strategy/DatabaseCacheStrategyDataSource` | 从 MySQL 读策略 |
| `service/DemoService` | 业务写法——三个查询只差 `cacheNames` |
| `web/WebController` | 演示接口，返回耗时与回源次数 |
| `db/schema.sql` | 建表脚本（首次启动自动执行） |

## 日志格式

`logback-spring.xml` 把 pattern 收成了 `%level %msg%n`——只留级别和内容，去掉了时间戳、PID、应用名、线程名和 logger 全限定名。演示项目里这些信息把真正要看的内容挤到了行尾。

```text
INFO Tomcat initialized with port 8080 (http)
DEBUG [SpringRedis]-装配-RedisClient4j 已就绪
DEBUG ==>  Preparing: SELECT * FROM `cache_strategy` WHERE `namespace` = ?
```

级别仍由 `application.yaml` 的 `logging.level.*` 控制，两处不冲突：Boot 在环境就绪后应用级别，`logback-spring.xml` 只管格式。

**一个坑**：父 pom 为测试提供了 `slf4j-jdk14`（`provided`），而 Boot 的 `repackage` 会把 provided 一起打进 `BOOT-INF/lib`。于是运行期同时存在 logback 和 JDK14 两个 SLF4J provider，SLF4J 会在日志系统初始化**之前**先往 stderr 打几句 `SLF4J(W): Class path contains multiple SLF4J providers.`——那几行没有级别前缀，正好破坏格式。已在 `spring-boot-maven-plugin` 的 `excludes` 里排除。

想连两个 banner（Spring Boot、MyBatis-Flex）一起去掉，加 `spring.main.banner-mode: off`。它们走 `System.out` 而不是日志，不受 pattern 影响。

## 两处容易踩的地方

**① 策略名必须来自 `DemoCacheBlock`**

`@Cacheable(cacheNames = "...")` 里的名字如果拼错，默认数据源会用一个默认策略顶上——缓存**照样能跑**，只是策略不是你声明的那份，而且**没有任何提示**。

**② Redis 序列化必须写入类型信息**

`GenericJacksonJsonRedisSerializer.builder().enableUnsafeDefaultTyping()` 这一行不能省：

- 不写类型信息 → 读回来是 `LinkedHashMap`，`@Cacheable` 转型抛 `ClassCastException`
- 同时负副本（"确认不存在"的哨兵对象）也还原不成原类型 → **防穿透失效**

## 与生产用法的差别

本 demo 用 `@Import(Cache4jSpring.class)` 显式引入。真实项目里这一步也可以省掉——starter 的 `META-INF/spring.factories` 会让 Boot 自动加载配置类，只需保证容器里有 `RedisTemplate<String, Object>`。
