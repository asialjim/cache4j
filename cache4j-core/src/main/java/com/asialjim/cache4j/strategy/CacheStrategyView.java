package com.asialjim.cache4j.strategy;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.Duration;

@Data
public class CacheStrategyView implements Serializable {
    @Serial
    private static final long serialVersionUID = 7040407917776355420L;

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
    private Duration localTtl;

    /**
     * 本地负副本 TTL 的倍率：本地空值 TTL = {@code centralNullTtl / 该值}。
     */
    private Integer localNullTtlDivisor;


    // --- 本地：版本对账

    /**
     * 对账间隔；单位=<strong>秒</strong>。
     */
    private Duration versionCheckInterval;

    /**
     * 对账抖动（绝对时长）；单位=<strong>秒</strong>。
     */
    private Duration versionJitter;

    /**
     * 数据源不可用时的重试退避；单位=<strong>秒</strong>。
     */
    private Duration versionRetryBackoff;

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
    private Duration hotWindow;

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
    private Duration hotSyncInterval;

    /**
     * 降热后的冷却时长，期间拒绝重新升热；单位=<strong>秒</strong>。
     */
    private Duration hotCooldown;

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
    private Duration globalWindow;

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
    private Duration centralTtl;

    /**
     * 中央负副本存活时长；单位=<strong>秒</strong>。
     */
    private Duration centralNullTtl;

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
     * 属性 → 视图。
     *
     * <h2>null 语义</h2>
     * <p>入参为 {@code null} 返回 {@code null}；每个字段独立处理——属性里的时长是
     * <b>秒</b>（{@code Long}，可为 {@code null}），视图里是 {@link Duration}。
     * 为 {@code null} 就保持 {@code null}，不做 {@code Duration.ofSeconds(null)} 这种拆箱。</p>
     *
     * <p>策略字段大量是可空包装类型（{@code Long} / {@code Integer} / {@code Double}），
     * 手工构造或库里某列为 {@code NULL} 时都可能是空值。视图层是给人看/改的入口，
     * 遇到空值应当原样呈现让使用者决定，而不是在这里替它编一个默认值。</p>
     *
     * @param cacheStrategy 策略属性，可为 {@code null}
     * @return 视图；入参为 {@code null} 时返回 {@code null}
     */
    public static CacheStrategyView viewOf(CacheStrategyProperty cacheStrategy) {
        if (cacheStrategy == null) {
            return null;
        }
        CacheStrategyView view = new CacheStrategyView();
        view.setNamespace(cacheStrategy.getNamespace());
        view.setDescription(cacheStrategy.getDescription());
        view.setVersion(cacheStrategy.getVersion());
        view.setLocalStrategy(cacheStrategy.getLocalStrategy());
        view.setLocalMaxSize(cacheStrategy.getLocalMaxSize());
        view.setLocalTtl(toDuration(cacheStrategy.getLocalTtl()));
        view.setLocalNullTtlDivisor(cacheStrategy.getLocalNullTtlDivisor());
        view.setVersionCheckInterval(toDuration(cacheStrategy.getVersionCheckInterval()));
        view.setVersionJitter(toDuration(cacheStrategy.getVersionJitter()));
        view.setVersionRetryBackoff(toDuration(cacheStrategy.getVersionRetryBackoff()));
        view.setReconcileBatchSize(cacheStrategy.getReconcileBatchSize());
        view.setReconcilePartitions(cacheStrategy.getReconcilePartitions());
        view.setHotThresholdQps(cacheStrategy.getHotThresholdQps());
        view.setCoolQps(cacheStrategy.getCoolQps());
        view.setHotWindow(toDuration(cacheStrategy.getHotWindow()));
        view.setHotWindowSlices(cacheStrategy.getHotWindowSlices());
        view.setMaxHotKeys(cacheStrategy.getMaxHotKeys());
        view.setHotSyncInterval(toDuration(cacheStrategy.getHotSyncInterval()));
        view.setHotCooldown(toDuration(cacheStrategy.getHotCooldown()));
        view.setCoordination(cacheStrategy.getCoordination());
        view.setSketchWidthBits(cacheStrategy.getSketchWidthBits());
        view.setSketchDepth(cacheStrategy.getSketchDepth());
        view.setHotReportPartitions(cacheStrategy.getHotReportPartitions());
        view.setHotReportBatchMax(cacheStrategy.getHotReportBatchMax());
        view.setCandidateCapacity(cacheStrategy.getCandidateCapacity());
        view.setGlobalWindow(toDuration(cacheStrategy.getGlobalWindow()));
        view.setGlobalHotQps(cacheStrategy.getGlobalHotQps());
        view.setGlobalCoolQps(cacheStrategy.getGlobalCoolQps());
        view.setGlobalDemoteWindows(cacheStrategy.getGlobalDemoteWindows());
        view.setGlobalStaleWindows(cacheStrategy.getGlobalStaleWindows());
        view.setGlobalClientEstimate(cacheStrategy.getGlobalClientEstimate());
        view.setCentralTtl(toDuration(cacheStrategy.getCentralTtl()));
        view.setCentralNullTtl(toDuration(cacheStrategy.getCentralNullTtl()));
        view.setCentralTtlJitter(cacheStrategy.getCentralTtlJitter());
        view.setFailOpen(cacheStrategy.getFailOpen());
        view.setAllowNoExpiry(cacheStrategy.getAllowNoExpiry());
        return view;
    }

    /**
     * 视图 → 属性。
     *
     * <h2>null 语义</h2>
     * <p>入参为 {@code null} 返回 {@code null}；{@link Duration} 为 null 时对应字段留空，
     * 不做 {@code null.toSeconds()} 这种拆箱。</p>
     *
     * <h2>精度</h2>
     * <p>视图里的 {@link Duration} 转回属性时按<b>整秒</b>截断——策略模型里的时长字段
     * 单位就是秒。前端传了带小数秒的值（如 {@code PT1.5S}）会被截成 1 秒，
     * 这里不做四舍五入：宁可往短了算，也不让一个"看起来 1.5 秒"的值在系统里
     * 悄悄变成 2 秒。</p>
     *
     * @param cacheStrategy 视图，可为 {@code null}
     * @return 策略属性；入参为 {@code null} 时返回 {@code null}
     */
    public static CacheStrategyProperty propertyOf(CacheStrategyView cacheStrategy) {
        if (cacheStrategy == null) {
            return null;
        }
        CacheStrategyProperty property = new CacheStrategyProperty();
        property.setNamespace(cacheStrategy.getNamespace());
        property.setDescription(cacheStrategy.getDescription());
        property.setVersion(cacheStrategy.getVersion());
        property.setLocalStrategy(cacheStrategy.getLocalStrategy());
        property.setLocalMaxSize(cacheStrategy.getLocalMaxSize());
        property.setLocalTtl(toSeconds(cacheStrategy.getLocalTtl()));
        property.setLocalNullTtlDivisor(cacheStrategy.getLocalNullTtlDivisor());
        property.setVersionCheckInterval(toSeconds(cacheStrategy.getVersionCheckInterval()));
        property.setVersionJitter(toSeconds(cacheStrategy.getVersionJitter()));
        property.setVersionRetryBackoff(toSeconds(cacheStrategy.getVersionRetryBackoff()));
        property.setReconcileBatchSize(cacheStrategy.getReconcileBatchSize());
        property.setReconcilePartitions(cacheStrategy.getReconcilePartitions());
        property.setHotThresholdQps(cacheStrategy.getHotThresholdQps());
        property.setCoolQps(cacheStrategy.getCoolQps());
        property.setHotWindow(toSeconds(cacheStrategy.getHotWindow()));
        property.setHotWindowSlices(cacheStrategy.getHotWindowSlices());
        property.setMaxHotKeys(cacheStrategy.getMaxHotKeys());
        property.setHotSyncInterval(toSeconds(cacheStrategy.getHotSyncInterval()));
        property.setHotCooldown(toSeconds(cacheStrategy.getHotCooldown()));
        property.setCoordination(cacheStrategy.getCoordination());
        property.setSketchWidthBits(cacheStrategy.getSketchWidthBits());
        property.setSketchDepth(cacheStrategy.getSketchDepth());
        property.setHotReportPartitions(cacheStrategy.getHotReportPartitions());
        property.setHotReportBatchMax(cacheStrategy.getHotReportBatchMax());
        property.setCandidateCapacity(cacheStrategy.getCandidateCapacity());
        property.setGlobalWindow(toSeconds(cacheStrategy.getGlobalWindow()));
        property.setGlobalHotQps(cacheStrategy.getGlobalHotQps());
        property.setGlobalCoolQps(cacheStrategy.getGlobalCoolQps());
        // 视图与属性两边都是 Integer，原样传递即可——
        // 这里原本写的是 Math.toIntExact(...)，既多余又会在空值时拆箱 NPE
        property.setGlobalDemoteWindows(cacheStrategy.getGlobalDemoteWindows());
        property.setGlobalStaleWindows(cacheStrategy.getGlobalStaleWindows());
        property.setGlobalClientEstimate(cacheStrategy.getGlobalClientEstimate());
        property.setCentralTtl(toSeconds(cacheStrategy.getCentralTtl()));
        property.setCentralNullTtl(toSeconds(cacheStrategy.getCentralNullTtl()));
        property.setCentralTtlJitter(cacheStrategy.getCentralTtlJitter());
        property.setFailOpen(cacheStrategy.getFailOpen());
        property.setAllowNoExpiry(cacheStrategy.getAllowNoExpiry());
        return property;
    }

    /**
     * 秒数转 {@link Duration}，空值保持空。
     *
     * @param seconds 秒数，可为 {@code null}
     * @return 时长；入参为 {@code null} 时返回 {@code null}
     */
    private static Duration toDuration(Long seconds) {
        return seconds == null ? null : Duration.ofSeconds(seconds);
    }

    /**
     * {@link Duration} 转秒数，空值保持空。
     *
     * <p>按整秒截断，理由见 {@link #propertyOf}。</p>
     *
     * @param duration 时长，可为 {@code null}
     * @return 秒数；入参为 {@code null} 时返回 {@code null}
     */
    private static Long toSeconds(Duration duration) {
        return duration == null ? null : duration.toSeconds();
    }
}
