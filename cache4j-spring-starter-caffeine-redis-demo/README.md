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

## 代码结构

| 文件 | 作用 |
|---|---|
| `Cache4jApplication` | Boot 启动类 |
| `DemoCacheBlock` | **缓存声明**——三种策略各一个 namespace |
| `config/Cache4jDemoConfiguration` | 引入 cache4j、声明扫描包、配置 Redis 序列化 |
| `service/DemoService` | 业务写法——三个查询只差 `cacheNames` |
| `web/WebController` | 演示接口，返回耗时与回源次数 |
| `db/schema.sql` | 建表脚本（首次启动自动执行） |

## 两处容易踩的地方

**① 策略名必须来自 `DemoCacheBlock`**

`@Cacheable(cacheNames = "...")` 里的名字如果拼错，默认数据源会用一个默认策略顶上——缓存**照样能跑**，只是策略不是你声明的那份，而且**没有任何提示**。

**② Redis 序列化必须写入类型信息**

`GenericJacksonJsonRedisSerializer.builder().enableUnsafeDefaultTyping()` 这一行不能省：

- 不写类型信息 → 读回来是 `LinkedHashMap`，`@Cacheable` 转型抛 `ClassCastException`
- 同时负副本（"确认不存在"的哨兵对象）也还原不成原类型 → **防穿透失效**

## 与生产用法的差别

本 demo 用 `@Import(Cache4jSpring.class)` 显式引入。真实项目里这一步也可以省掉——starter 的 `META-INF/spring.factories` 会让 Boot 自动加载配置类，只需保证容器里有 `RedisTemplate<String, Object>`。
