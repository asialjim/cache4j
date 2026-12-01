# Spring 集成

`cache4j` 通过 Spring 的 `Cache` 抽象接入，所以 `@Cacheable` / `@CachePut` / `@CacheEvict` 这些注解可以直接用，方法体不需要任何缓存代码。

---

## 一、装配

### 一键引入

```xml
<dependency>
    <groupId>com.asialjim.cache4j</groupId>
    <artifactId>cache4j-spring-starter-caffeine-redis</artifactId>
    <version>1.0.0</version>
</dependency>
```

这个 starter 通过 `spring.factories` / `AutoConfiguration.imports` 自动注册两个配置类：

```text
Cache4jSpringRedisConfiguration          Redis 客户端 + 中央缓存 + 版本探测器 + 热度探测器
Cache4jCaffeineRedisStarterConfiguration 本地缓存工厂（Caffeine）
```

### 还需要你提供的两样东西

**① 一个 `RedisTemplate<String, Object>`**

starter 刻意不绑具体连接方式，由你按环境配：

```java
@Bean
public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory factory) {
    RedisTemplate<String, Object> template = new RedisTemplate<>();
    template.setConnectionFactory(factory);
    template.setKeySerializer(StringRedisSerializer.UTF_8);
    template.setHashKeySerializer(StringRedisSerializer.UTF_8);
    // 值序列化器必须写入类型信息，见下文
    template.setValueSerializer(GenericJacksonJsonRedisSerializer
            .builder().enableUnsafeDefaultTyping().build());
    template.afterPropertiesSet();
    return template;
}
```

> **类型信息不能省**。不写类型信息，读回来是 `LinkedHashMap`，`@Cacheable` 转型抛 `ClassCastException`；同时负副本的哨兵对象也还原不成原类型，**防穿透静默失效**。

**② 缓存声明**

```java
@Configuration
@EnableCaching
@EnableCache4j
@Cache4jNamespacePackage("com.example.cache")
public class CacheConfig {
}
```

| 注解 | 作用 |
|---|---|
| `@EnableCaching` | Spring 自己的注解缓存开关 |
| `@EnableCache4j` | `@Import(Cache4jSpring.class)` + `@ComponentScan` |
| `@Cache4jNamespacePackage` | 告诉框架去哪些包找 `CacheBlock` 枚举 |

### 装配流程

```text
Cache4jSpring
  ├─ CacheStrategyReader      策略读取（带 _stg_ 自举缓存）
  ├─ CacheManager             Spring 的 CacheManager
  └─ KeyGenerator             默认 key 生成器

Cache4jSpringRedisConfiguration
  ├─ RedisClient4j            Redis 适配
  ├─ CentralCache4j.Provider  中央缓存工厂
  ├─ Cache4jKeyVersionDetector
  └─ Cache4jHotKeyDetector

Cache4jCaffeineRedisStarterConfiguration
  ├─ StaticLocalCache4j.Provider
  └─ DynamicLocalCache4j.Provider
```

**降级链**：这些 bean 都用 `ObjectProvider.getIfAvailable(默认实现)` 取，你不提供就走内置降级（比如没有中央缓存就用 `UnUsableCentralCache4j`，行为等价于"没有中央"）。所以**不需要 `@Primary`**，想覆盖就自己声明同类型 bean。

### `@Cache4jNamespacePackage` 的扫描时机

它标在**你自己的配置类**上。框架会在**容器就绪后**按注解反查，不依赖注解与 `@Import` 写在同一个类里。

之所以要延迟到那时：`ImportBeanDefinitionRegistrar` 只读得到"导入它的那个类"的元数据——走 `@EnableCache4j` 时那是框架自己的 `Cache4jSpring`，业务类上的注解永远读不到。

---

## 二、注解映射

| Spring 注解 | 底层调用 | 说明 |
|---|---|---|
| `@Cacheable` | `Cache.get(key)` → 未命中调用方法 → `Cache.put` | 默认路径 |
| `@Cacheable(sync = true)` | `Cache.get(key, Callable)` | 单飞责任交给 cache4j |
| `@CachePut` | `Cache.put` | 总会执行方法体，用返回值覆盖 |
| `@CacheEvict(key = ...)` | `Cache.evict` | 单条失效 |
| `@CacheEvict(allEntries = true)` | `Cache.clear` | **清空整个 namespace** |

### `Cache` 实现映射

```java
public final class Cache4jCache implements Cache {

    public ValueWrapper get(Object key)                    → delegate.lookup(key, strategy)
    public <T> T get(Object key, Class<T> type)            → delegate.lookup(key, strategy)
    public <T> T get(Object key, Callable<T> valueLoader)  → delegate.get(key, loader, strategy)
    public void put(Object key, Object value)              → delegate.put(key, value, strategy)
    public ValueWrapper putIfAbsent(Object key, Object v)  → delegate.putIfAbsent(key, v, strategy)
    public void evict(Object key)                          → delegate.evict(key, strategy)
    public void clear()                                    → delegate.clear(strategy)
}
```

**每次操作前现取一次策略**，而不是构造时绑死——这样运行期调整配置才有机会生效（受 `_stg_` 的 5 分钟延迟限制）。

### `putIfAbsent` 的原子性

```java
Lookup<Object> existing = delegate.putIfAbsent(key, value, strategy);
if (existing.isMiss()) {
    return null;                    // 没拿到旧值 = 我们写进去了
}
return new SimpleValueWrapper(existing.optional().orElse(null));
```

底层走 Redis 的单条 Lua 脚本：`EXISTS` 判定、`SET` 写入、`GET` 取旧值在**同一次往返**里完成。

早先这里是"`lookup` 判空 + `put`"，两步之间的窗口会让并发调用都判定为不存在，后者静默覆盖前者——`putIfAbsent` 的语义是"我是第一个"，不是"我检查时看起来没有别人"。

---

## 三、`sync = true`

### Spring 的两条路径

**`sync = false`（默认）** —— Spring 自己编排三步：

```text
CacheAspectSupport.execute()
  → Cache.get(key)                    查
  → 未命中则反射调用业务方法             Spring 调
  → Cache.put(key, result)             写回
```

**`sync = true`** —— 只调一个方法：

```text
CacheAspectSupport.executeSynchronized()
  → Cache.get(key, Callable)          Callable 内部包着业务方法
```

Spring 的 javadoc 写的是 `the loader is invoked at most once for a given key`——**它自己不保证，要你的实现保证**。而且不走 `put` 了，存回缓存也成了实现的责任。

### cache4j 怎么满足

```text
Cache4jCache.get(key, Callable)
  → Cache4jImpl.get(key, Supplier)
      → localCache4j.getWithRevision(k, () -> centralCache4j.get(k, loader, strategy))
           ├─ 本地命中 → 直接返回，不碰 loader
           └─ 本地未命中 → centralCache4j.get
                → singleFlight.once(centralKey, () -> loadAndFill(...))
```

`Callable` 只有抢到单飞的线程会调到它。**所以"最多执行一次"成立**——靠的是中央层那次 `singleFlight.once`，不是 Spring 的什么机制。

### 3 秒的时间边界

单飞等待超时默认 3 秒。业务方法超过它，等待的线程会各自再执行一次 `Callable`——这时"最多一次"被破坏。

| | 严格"最多一次" | 不卡死 |
|---|---|---|
| Spring 自带的 `ConcurrentMapCache` | ✓（`synchronized` 无限等） | ✗ |
| cache4j | ✗ 超时后可能重复 | ✓ |

这是刻意的取舍。业务方法可能跑很久时应当调大 `LocalSingleFlight` 的超时值。

### `unless` 不支持

`sync = true` 时 Spring 不支持 `unless`——这是 Spring 自己的限制，与实现无关。

---

## 四、`CacheManager`

```java
public final class Cache4jCacheManager implements CacheManager {

    public Cache getCache(String name)          // 按需创建，之后复用
    public Collection<String> getCacheNames()   // 已创建的缓存名
    public Cache register(String name)          // 预注册
    public Cache unregister(String name)        // 摘掉（返回被移除的）
}
```

### 按需创建

第一次 `getCache(name)` 时创建 `Cache4jCache`，之后 `caches.computeIfAbsent` 复用。

### `unregister` 的用途

`getCache` 只在 namespace 第一次被问时读策略。改了库里的策略之后，**摘掉再取**就能让它立刻生效，不必等 `_stg_` 过期：

```java
cacheManager.unregister("user:detail");
cacheManager.getCache("user:detail");    // 重新读策略，重建整条实例链
```

注意这会丢弃该 namespace 的全部本地副本。

---

## 五、非 Spring 环境

`cache4j-spring` 只是适配层，核心不依赖 Spring。不用 Spring 时直接装配：

```java
Cache4j<String, User> cache = new Cache4jImpl<>(
        strategy,
        StringKeyEncoder.INSTANCE,
        staticLocalProvider,
        dynamicLocalProvider,
        centralProvider);
```

Spring 相关的只有 `Cache4jCache`（`Cache` 适配）和 `Cache4jCacheManager`，其余模块都不认识 Spring。

---

## 六、常见问题

**`@Cacheable` 不生效**

按顺序检查：

1. `@EnableCaching` 加了没
2. `cacheManager` bean 在容器里没（`@EnableCache4j` 会带来）
3. `@Cacheable(cacheNames)` 里的名字是否与 `CacheBlock` 枚举的 namespace 一致——拼错不会报错，只是用一个默认策略顶上
4. 方法是 `public` 且从**外部**调用（同类内部调用不走代理）

**改了库里的策略没生效**

见 [STRATEGY.md](STRATEGY.md) 第六节：必须递增 `version`，且最多等 5 分钟（或 `unregister` 让它立刻重读）。

**多线程下 `putIfAbsent` 有时丢值**

不会了——底层是 Redis 单条 Lua 脚本的原子操作。如果仍遇到，检查是否绕过了 `Cache` 直接用了别的路径。
