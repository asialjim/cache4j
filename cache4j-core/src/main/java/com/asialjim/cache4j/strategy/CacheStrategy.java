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

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 一份缓存策略的运行时形态：一个 namespace 的全部行为参数。
 *
 * <h2>它决定什么</h2>
 * <ul>
 *   <li><b>本地怎么存</b>——用哪种 {@link LocalStrategy}、容量多大、TTL 多久；</li>
 *   <li><b>中央存多久</b>——正副本与负副本分开配，因为"不存在"这个结论很容易过时；</li>
 *   <li><b>怎么对账</b>——间隔、抖动、重试退避、批大小、分区数；</li>
 *   <li><b>怎么判热</b>——升降温阈值、统计窗口、热 key 上限、草图参数。</li>
 * </ul>
 *
 * <h2>为什么字段都是 {@link java.util.function.Supplier}</h2>
 * <p>策略会被反复读取（每判一次副本新鲜度、每算一次 TTL 都要问），用 {@code Supplier}
 * 让"读到的永远是当前值"，配置改了立刻生效，不必层层传参。</p>
 *
 * <p>代价是<b>不可序列化</b>：{@code Supplier} 写出去是 lambda 的隐藏类名，跨进程还原不回来。
 * 所以持久化走 {@link CacheStrategyProperty}（普通 POJO），读出来再转回本形态。
 * 两个形态并存是这套设计的必然结果，不是冗余。</p>
 *
 * <h2>快照：一次操作认哪份配置</h2>
 * <p>一次缓存操作常跨好几跳（本地读、中央读、回填、写版本）。中途策略若被改，
 * 前后几跳用的就是两套 TTL 与阈值，事后看日志无法解释。所以操作开始时先
 * {@link #snapshot()} 冻结一份，全程只用它——这就是那些 {@code *Snapshot} 参数的由来。</p>
 *
 * <h2>时长单位</h2>
 * <p>本类所有时长字段单位都是<b>秒</b>，没有例外。面向运维的单位选择
 * （"5 分钟"、"2 小时"）由上层换算好再落进来。</p>
 *
 * @author Asial Jim
 */
public record CacheStrategy(
        // 命名空间
        String namespace,
        Supplier<String> description,
        Supplier<Integer> version,
        // 本地策略函数
        Supplier<LocalStrategy> localStrategy,
        // 缓存快是否允许为空函数
        Supplier<Boolean> nullAble,
        Supplier<Long> localMaxSize,
        Supplier<Long> localTtl,
        Supplier<Integer> localNullTtlDivisor,
        // --- 本地：版本对账
        Supplier<Long> versionCheckInterval,
        Supplier<Long> versionJitter,
        Supplier<Long> versionRetryBackoff,
        Supplier<Integer> reconcileBatchSize,
        Supplier<Integer> reconcilePartitions,
        // --- 本地：热key
        Supplier<Long> hotThresholdQps,
        Supplier<Long> coolQps,
        Supplier<Long> hotWindow,
        Supplier<Integer> hotWindowSlices,
        Supplier<Integer> maxHotKeys,
        Supplier<Long> hotSyncInterval,
        Supplier<Long> hotCooldown,
        Supplier<String> coordination,
        Supplier<Integer> sketchWidthBits,
        Supplier<Integer> sketchDepth,
        Supplier<Integer> hotReportPartitions,
        Supplier<Integer> hotReportBatchMax,
        Supplier<Integer> candidateCapacity,
        Supplier<Long> globalWindow,
        Supplier<Long> globalHotQps,
        Supplier<Long> globalCoolQps,
        Supplier<Integer> globalDemoteWindows,
        Supplier<Integer> globalStaleWindows,
        Supplier<Integer> globalClientEstimate,
        Supplier<Long> centralTtl,
        Supplier<Long> centralNullTtl,
        Supplier<Double> centralTtlJitter,
        Supplier<Boolean> failOpen,
        Supplier<Boolean> allowNoExpiry
) {

    /**
     * 秒 → 毫秒。
     *
     * <p>本类<strong>不含时间单位</strong>：所有时长字段一律是"秒"。
     * 面向运维的单位选择（例如"5 分钟"、"2 小时"）由
     * {@code CacheStrategyAdministrator} 负责换算成秒之后再落到这里。</p>
     */
    public static final long MILLIS_PER_SECOND = 1_000L;

    /**
     * 把所有 {@code Supplier} 求值一次，冻结成一份固定值的策略。
     *
     * <h2>为什么需要快照</h2>
     * <p>本类的字段都是 {@code Supplier}，好处是永远读到当前值——配置改了立刻生效。
     * 但一次缓存操作往往要跨好几跳（本地读、中央读、回填、写版本），
     * 如果中途策略被改，前后几跳用的就是<b>两套 TTL 与阈值</b>，
     * 事后看日志完全无法解释为什么这个副本活得不长不短。</p>
     *
     * <p>快照把"这次操作认哪份配置"固定下来：操作开始时取一份，全程只用它。
     * 所以调用方看到的是 {@code CacheStrategy} 与一个 {@code *Snapshot} 参数成对出现。</p>
     *
     * <h2>实现方式</h2>
     * <p>先逐字段求值装进 {@link CacheStrategyProperty}，再 {@link CacheStrategyProperty#cacheStrategy()}
     * 转回来——此时那些 {@code Supplier} 已经退化成"返回同一个常量"的闭包。
     * 借道属性对象是为了复用同一套字段定义，不必维护第二份拷贝逻辑。</p>
     *
     * @return 冻结后的策略副本
     */
    public CacheStrategy snapshot() {
        CacheStrategyProperty snapshot = new CacheStrategyProperty();
        snapshot.setNamespace(namespace);
        Optional.ofNullable(localStrategy()).map(Supplier::get).map(Enum::name).ifPresent(snapshot::setLocalStrategy);

        //noinspection DuplicatedCode
        snapshot(version, snapshot::setVersion);
        snapshot(description, snapshot::setDescription);
        snapshot(localMaxSize, snapshot::setLocalMaxSize);
        snapshot(localTtl, snapshot::setLocalTtl);
        snapshot(localNullTtlDivisor, snapshot::setLocalNullTtlDivisor);
        snapshot(versionCheckInterval, snapshot::setVersionCheckInterval);
        snapshot(versionJitter, snapshot::setVersionJitter);
        snapshot(versionRetryBackoff, snapshot::setVersionRetryBackoff);
        snapshot(reconcileBatchSize, snapshot::setReconcileBatchSize);
        snapshot(reconcilePartitions, snapshot::setReconcilePartitions);
        snapshot(hotThresholdQps, snapshot::setHotThresholdQps);
        snapshot(coolQps, snapshot::setCoolQps);
        snapshot(hotWindow, snapshot::setHotWindow);
        snapshot(hotWindowSlices, snapshot::setHotWindowSlices);
        snapshot(maxHotKeys, snapshot::setMaxHotKeys);
        snapshot(hotSyncInterval, snapshot::setHotSyncInterval);
        snapshot(hotCooldown, snapshot::setHotCooldown);
        //noinspection DuplicatedCode
        snapshot(coordination, snapshot::setCoordination);
        snapshot(sketchWidthBits, snapshot::setSketchWidthBits);
        snapshot(sketchDepth, snapshot::setSketchDepth);
        snapshot(hotReportPartitions, snapshot::setHotReportPartitions);
        snapshot(hotReportBatchMax, snapshot::setHotReportBatchMax);
        snapshot(candidateCapacity, snapshot::setCandidateCapacity);
        snapshot(globalWindow, snapshot::setGlobalWindow);
        snapshot(globalHotQps, snapshot::setGlobalHotQps);
        snapshot(globalCoolQps, snapshot::setGlobalCoolQps);
        snapshot(globalDemoteWindows, snapshot::setGlobalDemoteWindows);
        snapshot(globalStaleWindows, snapshot::setGlobalStaleWindows);
        snapshot(globalClientEstimate, snapshot::setGlobalClientEstimate);
        snapshot(centralTtl, snapshot::setCentralTtl);
        snapshot(centralNullTtl, snapshot::setCentralNullTtl);
        snapshot(centralTtlJitter, snapshot::setCentralTtlJitter);
        snapshot(failOpen, snapshot::setFailOpen);
        snapshot(allowNoExpiry, snapshot::setAllowNoExpiry);
        return snapshot.cacheStrategy();
    }

    private <V> void snapshot(Supplier<V> supplier, Consumer<V> consumer) {
        Optional.ofNullable(supplier).map(Supplier::get).ifPresent(consumer);
    }

    /**
     * 下一次对账的时刻间隔（毫秒），带随机抖动。
     *
     * <p>抖动的用途是打散"多节点同时到点"：所有节点都是同一个进程启动、读同一份配置，
     * 固定间隔会让它们在同一秒一起打中央，形成周期性尖峰。加上抖动后这些时刻被摊开。</p>
     *
     * <pre>{@code
     * 实际间隔 = versionCheckInterval + random(0, versionJitter]
     * }</pre>
     *
     * <p>抖动只向"更长"的方向偏，不会比配置的间隔更短——否则配 30 秒却可能 25 秒就触发，
     * 与运维的心智模型不符。</p>
     */
    public long reconcileTimeIntervalMillis() {
        long base = this.versionCheckInterval.get() * MILLIS_PER_SECOND;
        Long jitter = this.versionJitter == null ? null : this.versionJitter.get();
        if (jitter != null && jitter > 0) {
            base += ThreadLocalRandom.current().nextLong(0L, jitter * MILLIS_PER_SECOND + 1L);
        }
        return base;
    }

    /**
     * 对账失败后的重试退避（毫秒）。
     *
     * <p>与 {@link #reconcileTimeIntervalMillis()} 分开：正常间隔是"多久核对一次"，
     * 退避是"刚失败过，先别急着再来"。中央故障时若不退避，每次读都会重试，
     * 把一次故障放大成流量风暴。</p>
     */
    public long reconcileRetryBackoffMillis() {
        Long backoff = this.versionRetryBackoff == null ? null : this.versionRetryBackoff.get();
        if (backoff == null || backoff <= 0) {
            return 1_000L;
        }
        return Math.max(1_000L, backoff * MILLIS_PER_SECOND);
    }

    /**
     * 这份策略是否允许缓存空值（即写负副本）。
     *
     * <p>允许时，查不到数据也会在中央留一个"确认不存在"的标记，用来挡穿透；
     * 不允许时查不到就是查不到，每次请求都会回源。</p>
     *
     * <p>开关取不到时返回 {@code false}（<b>不</b>缓存空值）。这个默认方向是有意的：
     * 误缓存空值的后果是"数据已经存在了但用户一直看到不存在"，比多几次回源严重得多。</p>
     *
     * <p>注意字段名是 {@code nullAble}（历史拼写），方法名是 {@code nullable}，
     * 两者不一致但都指向同一个概念。</p>
     *
     * @param cacheStrategy 策略
     * @return {@code true} 表示允许缓存空值
     */
    public static boolean nullable(CacheStrategy cacheStrategy) {
        return Optional.ofNullable(cacheStrategy.nullAble()).map(Supplier::get).orElse(false);
    }

    /**
     * 正副本在本地能活多久（毫秒）。
     *
     * <p>这是本地副本寿命的<strong>唯一计算入口</strong>：内存实现直接用，
     * Caffeine 实现把它转成纳秒——两处各算一套必然会在边界上分叉。</p>
     *
     * <p>{@code localTtl <= 0} 表示"不设过期"，此时返回 {@link Long#MAX_VALUE}，
     * 寿命由容量淘汰兜底。</p>
     *
     * @return 存活毫秒数；{@link Long#MAX_VALUE} 表示不过期
     */
    public long localTtlMillis() {
        long seconds = Optional.ofNullable(this.localTtl()).map(Supplier::get).orElse(30L);
        if (seconds <= 0L) {
            return Long.MAX_VALUE;
        }
        return seconds * 1_000L;
    }

    /**
     * 负副本在本地能活多久（毫秒）。
     *
     * <p>负副本要同时满足两个约束：比中央的空值标记更早消失（避免"本地还说不存在、
     * 中央已经忘了"），也不能比正副本活得更久（否则"不存在"的结论会远超数据保鲜期）。</p>
     *
     * <p>{@code centralNullTtl <= 0} 表示中央根本不缓存空值，此时返回 {@code 0}——
     * 本地也不该留负副本。</p>
     *
     * @return 存活毫秒数；{@code 0} 表示不留负副本
     */
    public long localNullTtlMillis() {
        long centralSeconds = Optional.ofNullable(this.centralNullTtl()).map(Supplier::get).orElse(30L);
        if (centralSeconds <= 0L) {
            return 0L;
        }
        int divisor = Math.max(1, Optional.ofNullable(this.localNullTtlDivisor()).map(Supplier::get).orElse(3));
        long derived = centralSeconds * 1_000L / divisor;
        long positive = localTtlMillis();
        return positive == Long.MAX_VALUE ? derived : Math.min(derived, positive);
    }

    /**
     * 算一条本地副本的<b>绝对过期时刻</b>（毫秒时间戳）。
     *
     * <h2>正副本与负副本用不同的 TTL</h2>
     * <p>值非空取 {@code localTtl}，值为空（负副本）取 {@code localNullTtl}。
     * 两者必须分开：空值代表"确认不存在"，而这个结论很容易过时——新用户注册、
     * 商品上架都会让它立刻变成错的，所以负副本的寿命必须显著短于正副本。</p>
     *
     * <h2>返回 {@code Long.MAX_VALUE} 表示永不过期</h2>
     * <p>这是<b>哨兵值</b>而不是"很久以后"。本地副本的 {@code expired()} 判断
     * 必须先排除它，否则永不过期的副本会在某个时刻被算成过期。</p>
     *
     * <p>注意 {@code localTtlMillis()} 返回的是毫秒，而策略字段配的是秒——
     * 换算在那儿做完了，这里拿到多少就加多少。</p>
     *
     * @param value 值；{@code null} 表示负副本
     * @return 过期时刻（毫秒时间戳），或 {@code Long.MAX_VALUE} 表示不过期
     */
    public long expireAt(Object value) {
        long duration = Objects.nonNull(value) ? localTtlMillis() : localNullTtlMillis();
        if (duration == Long.MAX_VALUE) {
            return Long.MAX_VALUE;
        }
        return System.currentTimeMillis() + duration;
    }
}
