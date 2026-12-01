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

package com.asialjim.cache4j.strategy;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.Optional;

/**
 * 一份缓存策略的<b>可持久化</b>形态。
 *
 * <p>{@link CacheStrategy} 与它的字段一一对应，但类型不同：
 * 前者字段全是 {@code Supplier}，只在进程内有效；本类是普通 POJO，
 * 可以落数据库、可以写 Redis、可以跨进程还原。</p>
 *
 * <h2>为什么必须有两个形态</h2>
 * <p>策略会被反复读取（每次判定本地副本是否新鲜都要问一次），用 {@code Supplier}
 * 是为了让"读到的永远是当前值"而不必层层传参。但同一个对象一旦要跨进程，
 * {@code Supplier} 就写不出去——写出去也是 lambda 的隐藏类名，重启后无法解析。
 * 所以持久化走本类，读到之后再 {@link #cacheStrategy()} 转成运行时形态。</p>
 *
 * <h2>时长单位</h2>
 * <p>本类所有时长字段的单位都是<b>秒</b>。这一点由 {@link CacheBlockTranslator} 保证，
 * 上下游不要再做换算——换算藏进某一层，就没人说得清"配了 60 到底活了多久"。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CacheStrategyProperty implements Serializable {
    public static final CacheStrategy noneLocalCacheStrategy = noneCacheStrategy().cacheStrategy();
    public static final CacheStrategy selfCacheStrategy = selfCacheStrategy().cacheStrategy();

    /**
     * 自举策略的<b>属性形态</b>。
     *
     * <p>{@link #selfCacheStrategy} 是 {@link CacheStrategy}，而 {@code CacheStrategy}
     * 是字段全为 {@code Supplier} 的 record——它只在进程内有意义，落到中央再读回来
     * 还原不成（{@code Supplier} 写出去是 lambda 的隐藏类名，带 JVM 启动哈希）。</p>
     *
     * <p>所以 {@code CacheStrategyReader} 的自举缓存以<b>本对象</b>为值类型，
     * 由它在需要时现算 {@code cacheStrategy()}。这里保留一份属性形态，
     * 是为了让"落中央的到底是什么"在代码里有个明确对照物。</p>
     */
    public static final CacheStrategyProperty selfCacheStrategyProperty = selfCacheStrategy();
    // --- 缓存生命 ---
    /**
     * 缓存命名空间，例如 {@code user:detail}。
     */
    private String namespace;

    /**
     * 用途说明，运维据此判断这个缓存是干什么用的。
     */
    private String description;
    /**
     * 策略版本号。
     *
     * <h2>这是一个<b>必须遵守</b>的约定</h2>
     * <p>本地缓存的容量与 TTL 是<b>容器创建时</b>定死的（Caffeine 的
     * {@code maximumSize} / {@code expireAfterWrite}、{@code BoundedMap4j} 的容量），
     * 运行时改不了。想让新配置生效，只能把存储换掉重建。</p>
     *
     * <p>而"要不要重建"的判据就是本字段：<b>运维每改一次策略，必须把 version 加一</b>。
     * 只改 TTL 或容量、不动 version，本地存储不会重建，配置不会生效——
     * 而且不会有任何报错，表现为"改了没用"。</p>
     *
     * <h2>为什么不用"比较策略内容"来判断</h2>
     * <p>内容比较要为三十多个字段写等价性判定，还得处理 {@code Supplier} 何时求值；
     * 一个显式的版本号既便宜又明确，也让"我改了什么"这件事有据可查。
     * 数据库那一列 {@code version INT} 就是给它用的。</p>
     *
     * <p>取不到时按 0 处理，与"从未改过"等价。</p>
     */
    private Integer version;

    /**
     * 本地策略：{@code NONE} / {@code STATIC} / {@code DYNAMIC}。
     */
    private String localStrategy;
    // --- 缓存生命 ---


    // --- 本地容量与TTL

    /**
     * 本地最大条目数；单位=个。
     */
    private Long localMaxSize;

    /**
     * 本地条目存活时长；单位=<strong>秒</strong>。
     */
    private Long localTtl;

    /**
     * 本地负副本 TTL 的倍率：本地空值 TTL = {@code centralNullTtl / 该值}。
     */
    private Integer localNullTtlDivisor;


    // --- 本地：版本对账

    /**
     * 对账间隔；单位=<strong>秒</strong>。
     */
    private Long versionCheckInterval;

    /**
     * 对账抖动（绝对时长）；单位=<strong>秒</strong>。
     */
    private Long versionJitter;

    /**
     * 数据源不可用时的重试退避；单位=<strong>秒</strong>。
     */
    private Long versionRetryBackoff;

    /**
     * 一次对账的批量大小；单位=个。
     */
    private Integer reconcileBatchSize;

    /**
     * 对账分区数；单位=个。
     */
    private Integer reconcilePartitions;


    // --- 本地：热 key 判定（仅 DYNAMIC）

    /**
     * 本地升热阈值；<strong>QPS，恒按每秒</strong>，不受时间单位影响。
     */
    private Long hotThresholdQps;

    /**
     * 本地降热阈值；<strong>QPS</strong>。
     */
    private Long coolQps;

    /**
     * 频次统计窗口；单位=<strong>秒</strong>。
     */
    private Long hotWindow;

    /**
     * 窗口切片数；单位=片。
     */
    private Integer hotWindowSlices;

    /**
     * 本地最多容纳的热点 key 数；单位=个。
     */
    private Integer maxHotKeys;

    /**
     * 热 key 上报间隔；单位=<strong>秒</strong>。
     */
    private Long hotSyncInterval;

    /**
     * 降热后的冷却时长，期间拒绝重新升热；单位=<strong>秒</strong>。
     */
    private Long hotCooldown;

    /**
     * 协调模式：{@code LOCAL} / {@code GLOBAL}。
     */
    private String coordination;

    /**
     * 频率草图宽度位数；单位=位。
     */
    private Integer sketchWidthBits;

    /**
     * 频率草图深度；单位=行。
     */
    private Integer sketchDepth;

    /**
     * 热 key 上报分区数；单位=个。
     */
    private Integer hotReportPartitions;

    /**
     * 单次上报批量上限；单位=个。
     */
    private Integer hotReportBatchMax;

    /**
     * 候选集合容量；单位=个。
     */
    private Integer candidateCapacity;


    // ------------------------------------------------------------------ 本地：中央侧阈值（仅 GLOBAL 协调）

    /**
     * 中央窗口长度；单位=<strong>秒</strong>。
     */
    private Long globalWindow;

    /**
     * 中央升热阈值；<strong>QPS</strong>。
     */
    private Long globalHotQps;

    /**
     * 中央降热阈值；<strong>QPS</strong>。
     */
    private Long globalCoolQps;

    /**
     * 连续多少个窗口低于冷却阈值才降热；单位=窗口。
     */
    private Integer globalDemoteWindows;

    /**
     * 多少个窗口无上报视为失联；单位=窗口。
     */
    private Integer globalStaleWindows;

    /**
     * 中央估算的客户端数量；单位=个。
     */
    private Integer globalClientEstimate;

    // --- 中央

    /**
     * 中央值存活时长；单位=<strong>秒</strong>。
     */
    private Long centralTtl;

    /**
     * 中央负副本存活时长；单位=<strong>秒</strong>。
     */
    private Long centralNullTtl;

    /**
     * 中央 TTL 抖动比例（0 ~ 0.5）。
     */
    private Double centralTtlJitter;

    /**
     * 中央不可用时是否降级放行（读按未命中、写按本地成功）。
     */
    private Boolean failOpen;

    /**
     * 是否允许无过期（{@code ttl} 为 0 表示永不过期）。
     */
    private Boolean allowNoExpiry;

    /**
     * 转成运行时形态。
     *
     * <h2>逐字段传的是方法引用，不是值</h2>
     * <p>看下面的实现：每一项都是 {@code this::getXxx}。也就是说产出的
     * {@link CacheStrategy} 里每个 {@code Supplier} 都绑在本对象上，
     * 本对象的字段被改了，策略读到的值就跟着变——这正是"配置改了立刻生效"的实现方式。</p>
     *
     * <p>反过来，想固定住某一刻的配置就用 {@code CacheStrategy.snapshot()}，
     * 它会把每个 {@code Supplier} 求值一次再重新包成常量。</p>
     *
     * <h2>为什么不缓存结果</h2>
     * <p>结果本身几乎没有成本（只是创建 record + 一堆方法引用），而缓存会让
     * "改字段"与"读策略"之间产生可见延迟，反而更难理解。</p>
     *
     * @return 运行时策略
     */
    public CacheStrategy cacheStrategy() {
        return new CacheStrategy(
                getNamespace(),
                this::getDescription,
                this::getVersion,
                () -> LocalStrategy.valueOf(getLocalStrategy()),
                () -> Optional.ofNullable(this.centralNullTtl).map(i -> i> 0).orElse(false),
                this::getLocalMaxSize,
                this::getLocalTtl,
                this::getLocalNullTtlDivisor,
                this::getVersionCheckInterval,
                this::getVersionJitter,
                this::getVersionRetryBackoff,
                this::getReconcileBatchSize,
                this::getReconcilePartitions,
                this::getHotThresholdQps,
                this::getCoolQps,
                this::getHotWindow,
                this::getHotWindowSlices,
                this::getMaxHotKeys,
                this::getHotSyncInterval,
                this::getHotCooldown,
                this::getCoordination,
                this::getSketchWidthBits,
                this::getSketchDepth,
                this::getHotReportPartitions,
                this::getHotReportBatchMax,
                this::getCandidateCapacity,
                this::getGlobalWindow,
                this::getGlobalHotQps,
                this::getGlobalCoolQps,
                this::getGlobalDemoteWindows,
                this::getGlobalStaleWindows,
                this::getGlobalClientEstimate,
                this::getCentralTtl,
                this::getCentralNullTtl,
                this::getCentralTtlJitter,
                this::getFailOpen,
                this::getAllowNoExpiry
        );
    }

    private static CacheStrategyProperty selfCacheStrategy() {
        CacheStrategyProperty object = new CacheStrategyProperty();
        object.setNamespace("_stg_");
        object.setDescription("缓存策略缓存块-自举缓存");
        object.setVersion(0);
        object.setLocalStrategy(LocalStrategy.STATIC.name());
        object.setLocalMaxSize(10_000L);
        object.setLocalTtl(5 * 60L);
        object.setLocalNullTtlDivisor(10);
        object.setVersionCheckInterval(10L);
        object.setVersionJitter(1L);
        object.setVersionRetryBackoff(1L);
        object.setReconcileBatchSize(1 << 6);
        object.setReconcilePartitions(1 << 4);
        object.setHotThresholdQps(null);
        object.setCoolQps(null);
        object.setHotWindow(null);
        object.setHotWindowSlices(null);
        object.setMaxHotKeys(null);
        object.setHotSyncInterval(null);
        object.setHotCooldown(null);
        object.setCoordination(null);
        object.setSketchWidthBits(null);
        object.setSketchDepth(null);
        object.setHotReportPartitions(null);
        object.setHotReportBatchMax(null);
        object.setCandidateCapacity(null);
        object.setGlobalWindow(null);
        object.setGlobalHotQps(null);
        object.setGlobalCoolQps(null);
        object.setGlobalDemoteWindows(null);
        object.setGlobalStaleWindows(null);
        object.setGlobalClientEstimate(null);

        // --- 中央
        // 单位统一为秒：原 5 小时 → 18000 秒；原 1 小时 → 3600 秒
        object.setCentralTtl(5L * 60 * 60);
        object.setCentralNullTtl(60L * 60);
        object.setCentralTtlJitter(0.01);
        object.setFailOpen(true);
        object.setAllowNoExpiry(null);
        return object;
    }


    private static CacheStrategyProperty noneCacheStrategy() {
        CacheStrategyProperty object = new CacheStrategyProperty();
        object.setNamespace("_NONE_LOCAL_STRATEGY_");
        object.setDescription("NONE本地策略");
        object.setVersion(0);
        object.setLocalStrategy(LocalStrategy.NONE.name());
        object.setLocalMaxSize(10_000L);
        object.setLocalTtl(5 * 60L);
        object.setLocalNullTtlDivisor(10);
        object.setVersionCheckInterval(10L);
        object.setVersionJitter(1L);
        object.setVersionRetryBackoff(1L);
        object.setReconcileBatchSize(1 << 6);
        object.setReconcilePartitions(1 << 4);
        object.setHotThresholdQps(null);
        object.setCoolQps(null);
        object.setHotWindow(null);
        object.setHotWindowSlices(null);
        object.setMaxHotKeys(null);
        object.setHotSyncInterval(null);
        object.setHotCooldown(null);
        object.setCoordination(null);
        object.setSketchWidthBits(null);
        object.setSketchDepth(null);
        object.setHotReportPartitions(null);
        object.setHotReportBatchMax(null);
        object.setCandidateCapacity(null);
        object.setGlobalWindow(null);
        object.setGlobalHotQps(null);
        object.setGlobalCoolQps(null);
        object.setGlobalDemoteWindows(null);
        object.setGlobalStaleWindows(null);
        object.setGlobalClientEstimate(null);

        // --- 中央
        // 单位统一为秒：原 5 小时 → 18000 秒；原 1 小时 → 3600 秒
        object.setCentralTtl(5L * 60 * 60);
        object.setCentralNullTtl(60L * 60);
        object.setCentralTtlJitter(0.01);
        object.setFailOpen(true);
        object.setAllowNoExpiry(null);
        return object;
    }
}
