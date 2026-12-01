/*
 * Copyright 2014-2026 <a href="mailto:asialjim@qq.com">Asial Jim</a>
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.asialjim.cache4j.local;

import com.asialjim.cache4j.Cache4jKeyVersion;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.strategy.CacheStrategy;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * 带版本对账的本地缓存骨架。
 *
 * <p>本地副本最大的风险不是过期，而是<b>别人已经改了、而我还以为自己是新的</b>。
 * 版本机制就是用来发现这件事的：每条副本记住写入时的版本，读取时与中央的当前版本比对，
 * 不一致就丢弃重取。</p>
 *
 * <h2>为什么批量对账而不是逐条校验</h2>
 * <p>逐条校验意味着每次读都要问一次中央，本地缓存等于白做。这里按 namespace 维护
 * 时间信号量：到点后的<b>那一次</b>访问由当前线程把本地已知的全部 key 版本批量取回，
 * 一次性核对完毕；中间的所有读都不产生额外的中央往返。</p>
 *
 * <p>首次访问只设点、不做 I/O——冷启动的第一个请求不该为了对账再打一次中央。
 * 代价是第一次对账延后一个周期，换来的是启动风暴时没有额外的读放大。</p>
 *
 * <h2>版本表是有界的</h2>
 * <p>版本表随 key 数量增长，所以按策略的容量上限做了收缩。条目被挤掉时版本回落 0，
 * 下次读会被判成「版本变了」而回源一次——这是保守方向的偏差，不会导致读到旧值。</p>
 */
@RequiredArgsConstructor
public abstract class AbstractVersionedLocalCache4j<V> implements VersionedLocalCache4j<V> {
    // size 最大与进程的缓存块数量一致
    private final Map<String, Integer> strategyVersionMap = new ConcurrentHashMap<>();
    private final Map<String, Long> reconcileTimeMap = new ConcurrentHashMap<>();

    // 过期需要清理
    private final Map<String, Map<Integer, BoundedSet4j<String>>> partitionMap = new ConcurrentHashMap<>();
    private final Map<String, BoundedMap4j<String, Long>> strategyKeyVersionMap = new ConcurrentHashMap<>();

    /**
     * 当前底层存储是按哪一版策略建的。
     *
     * <p>策略里的容量、TTL 这类参数是<b>容器创建时</b>就定死的（Caffeine 的
     * {@code maximumSize}/{@code expireAfter}、{@code BoundedMap4j} 的容量），
     * 之后改不动。所以配置变更只能靠<b>重建存储</b>来生效。</p>
     *
     * <p>用 {@link AtomicReference} 而不是普通字段：读路径极频繁，一个 volatile 读
     * 就够了，不需要为了"是否是最新版本"去抢锁。</p>
     */
    private final AtomicReference<Integer> storageStrategyVersion = new AtomicReference<>();

    private BoundedMap4j<String, Long> newVersionMap(int capacity) {
        return BoundedMap4j.lru(capacity);
    }

    private BoundedSet4j<String> newBoundedKeySet(int capacity) {
        return BoundedSet4j.lru(capacity);
    }

    /**
     * 基于中央缓存的版本探测器
     */
    protected final Cache4jKeyVersionDetector centralCache4jKeyVersionDetector;

    /**
     * 本类的日志器。
     */
    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractVersionedLocalCache4j.class);

    @Override
    public final Cache4jKeyVersion keyVersion(String key, CacheStrategy strategy) {
        ensureStorageUpToDate(strategy);
        // 对账
        reconcileIfAbsent(key, strategy);
        return Cache4jKeyVersion.defaultValueOf(key, () -> version(key, strategy));
    }


    /**
     * 读本地记录的版本号。
     *
     * <p>整个版本表不存在、或表里没有这个 key 时返回 {@code 0L}，<b>不</b>返回 {@code null}。
     * 版本比较只看"相不相等"，一个稳定的 {@code 0L} 意味着"未知版本"，
     * 与中央的某个具体版本比下来必然是"不一致"，于是触发一次回源——
     * 这是保守方向的偏差，宁可多回源一次，也不会把旧副本当成新的用。</p>
     *
     * @param key      逻辑 key
     * @param strategy 策略
     * @return 本地版本；未知时为 0
     */
    protected Long version(String key, CacheStrategy strategy) {
        BoundedMap4j<String, Long> versionMap = strategyKeyVersionMap.get(strategy.namespace());
        // 整个缓存块的版本表都没有
        if (Objects.isNull(versionMap))
            return 0L;
        Long l = versionMap.get(key);
        Long resolved = optOrElse(l, 0L);
        LOGGER.debug("[{}]-{}-{}", "版本对账", "读本地版本",
                "ns=" + strategy.namespace() + " key=" + key + " version=" + resolved);
        return resolved;
    }

    /**
     * @param strategy 策略
     * @return 下一次对账时刻（毫秒）；{@code null} 表示尚未设点
     */
    private Long nextReconcileTime(CacheStrategy strategy) {
        return reconcileTimeMap.get(strategy.namespace());
    }

    /**
     * 判断此刻是否该做一次对账，并顺手推进下一次的时间点。
     *
     * <h2>首次设点不做 I/O</h2>
     * <p>第一次调用只把下一次时刻记下来、返回 {@code false}，不打中央。
     * 冷启动时第一个请求若顺手触发对账，等于给启动路径加了一次额外的中央往返，
     * 而那时本地压根没有副本需要核对。代价是首次对账延后一个周期。</p>
     *
     * <h2>到点即推进，不等对账结果</h2>
     * <p>时间点在这里就往前推了，不管后面的对账成不成功。失败时由
     * {@link #postponeReconcile} 单独改成退避时刻——两者是"正常节拍"与"故障节拍"，
     * 不该混在同一个计数器里。</p>
     *
     * @param strategy 策略
     * @return {@code true} 表示这一次访问应当执行对账
     */
    protected boolean reconcileNeed(CacheStrategy strategy) {
        String namespace = strategy.namespace();
        Long next = nextReconcileTime(strategy);
        long now = System.currentTimeMillis();
        if (next == null) {
            // 首次只设点，不做 I/O：冷启动的第一个请求不该为了对账再打一次中央。
            // 代价是第一次对账延后一个周期，换来的是"启动风暴"时没有额外的读放大。
            reconcileTimeMap.put(namespace, now + strategy.reconcileTimeIntervalMillis());
            LOGGER.debug("[{}]-{}-{}", "版本对账", "首次设点",
                    "ns=" + namespace + " 本周期内不对账");
            return false;
        }
        if (now < next) {
            return false;
        }
        reconcileTimeMap.put(namespace, now + strategy.reconcileTimeIntervalMillis());
        LOGGER.debug("[{}]-{}-{}", "版本对账", "到期", "ns=" + namespace + " 开始对账");
        return true;
    }

    private static <T> T optOrElse(T t, T other){
        return Objects.nonNull(t) ? t : other;
    }

    private static  <T> T optOrElse(Supplier<T> supplier, T other){
        if (Objects.isNull(supplier))
            return other;
        T t = supplier.get();
        return optOrElse(t,other);
    }

    /**
     * 确保底层存储与传入策略的版本一致；不一致就重建。
     *
     * <h2>为什么需要它</h2>
     * <p>策略里的容量与 TTL 是<b>容器创建时</b>定死的——Caffeine 的
     * {@code maximumSize}/{@code expireAfterWrite}、{@code BoundedMap4j} 的容量，
     * 都是建的时候传进去的，之后没有接口能改。所以运维在库里调整了这些参数，
     * 光让门面层读到新策略没用，必须把存储本身换掉。</p>
     *
     * <h2>为什么比的是 {@code version()} 而不是策略对象</h2>
     * <p>{@code CacheStrategyReader} 每次都从属性对象现算一个新的
     * {@code CacheStrategy}，对象身份永远不同——比身份会导致每次读都重建。
     * {@code version()} 是运维显式递增的版本号，是唯一稳定的判据。</p>
     *
     * <h2>重建会丢光本地副本</h2>
     * <p>这是必然的，也是应该的：策略都换了，旧副本是按旧 TTL、旧容量放进去的，
     * 留着只会让行为难以解释。重建后这个 namespace 的本地缓存从零开始。</p>
     *
     * <h2>并发</h2>
     * <p>先用一次无锁读挡掉常态（绝大多数调用），真需要重建时才进同步块，
     * 并且进去后双检——重建是低频事件，不值得为了它让每次读都抢锁。</p>
     *
     * @param strategy 本次操作使用的策略
     */
    protected final void ensureStorageUpToDate(CacheStrategy strategy) {
        int latest = strategyVersionOf(strategy);
        Integer current = storageStrategyVersion.get();
        if (current != null && current == latest) {
            return;
        }
        if (current == null) {
            // 还没记过版本：构造时建的那个容器本来就是按当前策略来的，直接认下来。
            // 这里不能走重建——首次调用若触发重建，会把构造后刚积累的状态（比如已经
            // 读热的热 key）全部清掉，表现成"第一次写就丢缓存"。
            storageStrategyVersion.compareAndSet(null, latest);
            return;
        }
        synchronized (this) {
            current = storageStrategyVersion.get();
            if (current != null && current == latest) {
                // 双检：等待期间别的线程已经重建好了
                return;
            }
            // 先把版本标记成新的，再重建。
            // 顺序不能反：rebuildStorage 里丢弃旧容器时，存储层的淘汰回调
            // （如 Caffeine 的 removalListener）会反向调到 whenLocalCacheExpired，
            // 那个入口也要做版本检查。若此时版本还是旧的，就会判定"又该重建"，
            // 而 synchronized 可重入、不会挡住，于是变成无限递归。
            storageStrategyVersion.set(latest);
            // 旧策略留下的状态一律作废：版本表、对账时刻、分区索引都按旧参数建的
            strategyVersionMap.clear();
            reconcileTimeMap.clear();
            partitionMap.clear();
            strategyKeyVersionMap.clear();
            rebuildStorage(strategy);
            LOGGER.debug("[{}]-{}-{}", "版本对账", "重建本地存储","ns=" + strategy.namespace() + " version " + current + " -> " + latest+ "（本地副本已全部失效）");
        }
    }

    /**
     * 记下"当前容器是按哪一版策略建的"。
     *
     * <p>子类在构造器里建完容器后调用一次。有了这个基准，
     * {@link #ensureStorageUpToDate} 才能在首次调用时直接放行，
     * 而不是把构造后的初始状态误当成"需要重建"。</p>
     *
     * <p>即便子类忘了调，{@code ensureStorageUpToDate} 也会在第一次遇到
     * {@code null} 时把当前版本认下来——只是那样第一次调用就少了一层语义保护。</p>
     *
     * @param strategy 构造容器时使用的策略
     */
    protected final void markStorageBuilt(CacheStrategy strategy) {
        storageStrategyVersion.set(strategyVersionOf(strategy));
    }

    /**
     * 按新策略重建底层存储。
     *
     * <p>由子类实现：只有它知道自己的容器是什么（{@code BoundedMap4j}、Caffeine、
     * 或者一堆热点判定用的表）。父类负责判断"要不要重建"，子类负责"怎么重建"。</p>
     *
     * @param strategy 新策略
     */
    protected abstract void rebuildStorage(CacheStrategy strategy);

    /**
     * 取策略的版本号，{@code null} 一律当 0。
     *
     * @param strategy 策略
     * @return 版本号；未配置时为 0
     */
    private static int strategyVersionOf(CacheStrategy strategy) {
        Supplier<Integer> supplier = strategy.version();
        if (supplier == null) {
            return 0;
        }
        Integer version = supplier.get();
        return version == null ? 0 : version;
    }

    /**
     * 把调用方指定的版本记进本地版本表。
     *
     * <p>与"读时顺手记版本"不同：这里的版本来自中央的写入返回值，
     * 是这份值<b>真实对应的</b>版本，不是查出来的。
     *
     * <p>只写表、不碰副本——副本由各策略自己决定写不写。</p>
     *
     * @param key      逻辑 key
     * @param revision 版本号
     * @param strategy 策略
     */
    protected void recordVersion(String key, long revision, CacheStrategy strategy) {
        ensureStorageUpToDate(strategy);
        keyVersionMap(strategy).put(key, revision);
        LOGGER.debug("[{}]-{}-{}", "版本对账", "记版本",
                "ns=" + strategy.namespace() + " key=" + key + " version=" + revision);
    }

    private BoundedMap4j<String, Long> keyVersionMap(CacheStrategy strategy) {
        int intExact = Math.toIntExact(optOrElse(strategy.localMaxSize(),1_000L));
        return strategyKeyVersionMap.computeIfAbsent(strategy.namespace(), s -> this.newVersionMap(intExact));
    }

    private void reconcileIfAbsent(String key, CacheStrategy strategy) {
        partitionPopulate(key, strategy);
        // 需要对账
        if (reconcileNeed(strategy))
            // 对账
            reconcile(key, strategy);
    }

    /**
     * 单条本地副本失效。
     *
     * @param key      逻辑 key
     * @param strategy 策略
     * @see #whenLocalCacheExpired(java.util.Set, CacheStrategy)
     */
    protected void whenLocalCacheExpired(String key, CacheStrategy strategy) {
        whenLocalCacheExpired(Set.of(key), strategy);
    }

    /**
     * 一批本地副本失效：从分区索引、版本表里摘掉，并删掉副本本身。
     *
     * <h2>三个地方都要清</h2>
     * <ol>
     *   <li>{@code partitionMap}——对账分桶的索引，不清的话下次对账还会去核对已经不存在的 key；</li>
     *   <li>{@code versionMap}——版本表，留着只是占内存；</li>
     *   <li>副本本身——由子类的 {@link #delete} 完成，因为它才知道副本存在哪。</li>
     * </ol>
     *
     * <h2>为什么用 get + 判空而不是 computeIfAbsent</h2>
     * <p>这里只是清理。<b>没有</b>这张表说明这个 namespace 从来没记过版本，
     * 那就更没有什么要删的——为了删一条不存在的记录而造一张空表，纯属浪费。
     * 早先这里漏了判空：TTL 过期由 Caffeine 的 removalListener 触发时，
     * 尚未记录过版本的 namespace 会拿到 {@code null} 并直接 NPE。</p>
     *
     * @param keys     要失效的逻辑 key 集合
     * @param strategy 策略
     */
    protected void whenLocalCacheExpired(Set<String> keys, CacheStrategy strategy) {
        ensureStorageUpToDate(strategy);
        Map<Integer, BoundedSet4j<String>> map = this.partitionMap.get(strategy.namespace());
        if (Objects.nonNull(map)) {
            map.forEach((k, v) -> keys.forEach(v::remove));
        }

        // 与上面的 partitionMap 一致：用 get + 判空，而不是 computeIfAbsent —
        // 这里只是清理，不该为了删一条不存在的记录而给该 namespace 造一张空表。
        // 之前这里漏了判空：TTL 过期由 Caffeine 的 removalListener 触发时，
        // 尚未记录过版本的 namespace 会让 versionMap 为 null，直接 NPE。
        BoundedMap4j<String, Long> versionMap = strategyKeyVersionMap.get(strategy.namespace());
        for (String key : keys) {
            if (versionMap != null) {
                versionMap.remove(key);
            }
            delete(key, strategy);
        }
    }

    /**
     * 删除一条本地副本。
     *
     * <p>由子类实现：只有它知道副本存在哪（{@code BoundedMap4j} 还是 Caffeine、
     * 用逻辑 key 还是带版本的 {@code localKey}）。骨架类只负责决定"什么时候该删"。</p>
     *
     * <p>删除不存在的 key 应当是安全的空操作——对账、TTL 过期、显式 evict 三条路径
     * 都可能删到同一份副本。</p>
     *
     * @param key      逻辑 key
     * @param strategy 策略
     */
    protected abstract void delete(String key, CacheStrategy strategy);

    private static int partitionSetCapacity(CacheStrategy strategy) {
        long maxSize = optOrElse(strategy.localMaxSize(),1_000L);
        int i = optOrElse(strategy.reconcilePartitions(),16);
        return Math.toIntExact((maxSize / i) + 1);
    }

    /**
     * key 的分区编号计算
     * 需要保证分区一致性：只要key是固定的，那么计算出来的结果就是一致的
     */
    protected final int partitionCode(String key, CacheStrategy strategy) {
        //  对账分区数；单位=个。
        int reconcilePartitions = optOrElse(strategy.reconcilePartitions(),16);
        return Math.floorMod(key.hashCode(), reconcilePartitions);
    }

    private void partitionPopulate(String key, CacheStrategy strategy) {
        int capacity = partitionSetCapacity(strategy);
        Map<Integer, BoundedSet4j<String>> map = strategyPartitionMap(strategy);
        int partition = partitionCode(key, strategy);
        BoundedSet4j<String> original = map.computeIfAbsent(partition, integer -> this.newBoundedKeySet(capacity));
        original.add(key);
        //strategyPartitionSet(key, strategy).add(key);
    }

    private Map<Integer, BoundedSet4j<String>> strategyPartitionMap(CacheStrategy strategy) {
        // 版本号
        Integer version = strategyVersionMap.computeIfAbsent(strategy.namespace(), s -> getCacheStrategy().version().get());
        Integer nowVersion = strategy.version().get();
        // 缓存策略版本号不一致，清理对应策略的分区信息
        if (!Objects.equals(version, nowVersion))
            partitionMap.remove(strategy.namespace());

        return partitionMap.computeIfAbsent(strategy.namespace(), stg -> new ConcurrentHashMap<>());
    }

    /**
     * 算出这一次对账要核对哪些 key。
     *
     * <h2>本地 key 少就全量核对</h2>
     * <p>总数没超过 {@code reconcileBatchSize} 时直接全给——分桶的收益抵不上分桶本身的成本。</p>
     *
     * <h2>多了就按哈希分桶，一次只核对一个桶</h2>
     * <p>把 key 空间按 {@code hashCode % reconcileBatchSize} 切成固定数量的桶，
     * 用"当前正在访问的这个 key"决定这次核哪一桶。这样每次对账的请求量恒定，
     * 不随本地 key 总数增长；而每个桶都会在若干次对账周期内被轮到。</p>
     *
     * <p>当前 key 本身<b>必定</b>包含在结果里——它是这次访问真正关心的那一个，
     * 不能因为分桶被漏掉。</p>
     *
     * @param key      当前正在访问的逻辑 key
     * @param strategy 策略
     * @return 本次要核对的 key 集合
     */
    private Set<String> strategyPartitionSet(String key, CacheStrategy strategy) {
        // 批量对账个数
        int reconcileBatchSize = Optional.of(strategy).map(CacheStrategy::reconcileBatchSize).map(Supplier::get).orElse(32);
        Map<Integer, BoundedSet4j<String>> strategyPartitionMap = strategyPartitionMap(strategy);
        int strategyPartitionKeySize = strategyPartitionKeySize(strategyPartitionMap);
        if (strategyPartitionKeySize <= reconcileBatchSize)
            return allStrategyPartitionKey(strategyPartitionMap);

        int capacity = partitionSetCapacity(strategy);
        BoundedSet4j<String> original = strategyPartitionMap(strategy).computeIfAbsent(partitionCode(key, strategy), integer -> this.newBoundedKeySet(capacity));
        Set<String> collection = new HashSet<>();

        int i = Math.floorMod(key.hashCode(), reconcileBatchSize);
        for (String s : original.snapshot()) {
            int k = Math.floorMod(s.hashCode(), reconcileBatchSize);
            if (i == k)
                collection.add(s);
        }
        collection.add(key);
        return collection;
    }

    private int strategyPartitionKeySize(Map<Integer, BoundedSet4j<String>> map) {
        AtomicInteger count = new AtomicInteger(0);
        map.forEach((k, v) -> count.addAndGet(v.size()));
        return count.get();
    }

    private Set<String> allStrategyPartitionKey(Map<Integer, BoundedSet4j<String>> map) {
        Set<String> set = new HashSet<>();
        map.forEach((k, v) -> set.addAll(v.snapshot()));
        return set;
    }

    /**
     * 执行一次对账：批量取回中央版本，与本地的逐一比对。
     *
     * <p>失败时把下一次对账推迟到退避时刻，然后把异常继续抛出去——
     * 上层需要知道"这次没核对成"，而退避保证中央故障期间不会每个读都重试。
     * 少了这一步，一次中央抖动会被放大成全站流量风暴。</p>
     *
     * @param key      触发本次对账的逻辑 key
     * @param strategy 策略
     */
    protected void reconcile(String key, CacheStrategy strategy) {
        // 根据key计算需要对账那些key
        Set<String> keys = strategyPartitionSet(key, strategy);
        try {
            // 分区版本号
            Map<String, Long> partitionVersionMap = this.centralCache4jKeyVersionDetector.partitionVersion(keys, strategy);
            // 执行对账
            doReconcile(partitionVersionMap, keys, strategy);
        } catch (RuntimeException e) {
            // 对账失败：把下一次对账推后到退避时刻，而不是等下一个正常周期。
            // 中央故障期间若每个读都重试，一次故障会被放大成流量风暴。
            postponeReconcile(strategy);
            throw e;
        }
    }

    /**
     * 把下一次对账推后到 {@code versionRetryBackoff} 之后。
     *
     * <p>只在失败路径上调用。它取代的是"正常节拍"，所以中央恢复后
     * 不会立刻又撞上一次失败，而是等完退避再说。</p>
     *
     * @param strategy 策略
     */
    private void postponeReconcile(CacheStrategy strategy) {
        reconcileTimeMap.put(strategy.namespace(),
                System.currentTimeMillis() + strategy.reconcileRetryBackoffMillis());
    }

    /**
     * 执行对账：用中央的版本结论更新本地状态。
     *
     * <h2>它只做两件事</h2>
     * <ol>
     *   <li><b>更新版本表</b>——把中央的版本写进本地，下次拼 {@code localKey} 就用新版本；</li>
     *   <li><b>删除中央已不存在的 key</b>——中央那边数据没了，版本 field 也没了，
     *       本地光靠版本永远发现不了"这个 key 被删了"，只能靠对账来清。</li>
     * </ol>
     *
     * <h2>它<b>不</b>做的事：删除版本变了的副本</h2>
     * <p>不需要。版本一变，拼出来的 {@code localKey} 就变，旧副本自然不命中——
     * 它会靠 TTL 或容量淘汰自己退场。这正是"版本进 key"这个设计的价值：
     * <b>把"失效"变成"自然不命中"</b>，省掉一次遍历清理。</p>
     *
     * <p>反过来说，如果哪天有人把版本从 key 里拿出来、改成写在 value 上，
     * 这里就必须补上"版本不一致则删除"，否则副本会一直命中旧值。</p>
     *
     * @param partitionVersionMap 中央返回的 key → 版本；<b>不含</b>的 key 视为已在中央删除
     * @param keys                本次参与对账的 key
     * @param strategy            策略
     */
    protected void doReconcile(Map<String, Long> partitionVersionMap, Set<String> keys, CacheStrategy strategy) {
        // 本地保存的版本号
        BoundedMap4j<String, Long> stringIntegerMap = keyVersionMap(strategy);
        stringIntegerMap.putAll(partitionVersionMap);

        // 遍历需要对账的key
        for (String key : keys) {
            // 中央缓存有该key的版本号
            if (partitionVersionMap.containsKey(key)) {
                continue;
            }

            // 中央缓存没有该key的版本号，主动删除
            whenLocalCacheExpired(key, strategy);
        }
    }

}
