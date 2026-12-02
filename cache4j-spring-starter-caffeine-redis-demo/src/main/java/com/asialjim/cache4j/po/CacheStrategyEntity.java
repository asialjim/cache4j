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

package com.asialjim.cache4j.po;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.io.Serializable;

/**
 * 缓存策略的持久化形态。
 *
 * <h2>与 {@code CacheStrategyProperty} 字段一对一</h2>
 * <p>这里刻意<b>不裁剪、不改名、不改类型</b>：{@code CacheStrategyProperty} 有什么字段，
 * 这里就有什么字段，名字和类型完全一致。两个好处：</p>
 *
 * <ul>
 *   <li><b>映射是零配置的</b>：同名字段由 MapStruct 直接对拷，不需要写一行 {@code @Mapping}，
 *       也不会因为漏写某个字段而静默丢失配置；</li>
 *   <li><b>不会出现单位错配</b>：{@code localTtl} 在两边都是"秒"。如果这边叫
 *       {@code localTtlSeconds}，那边叫 {@code localTtl}，就必须有人记得换算——
 *       而这类换算漏掉一次，缓存就会安静地活成 16 个小时。</li>
 * </ul>
 *
 * <p>保持一对一的代价是宽表（36 列）。这是值得的：策略是<b>低频写入、低频读取</b>的配置表，
 * 列多的成本远低于"某个字段没落库、线上调不动"的排查成本。</p>
 *
 * <h2>两个额外的运维字段</h2>
 * <p>{@link #enabled} 与 {@link #updatedAt} 不属于策略属性本身，是这张表作为"配置存储"额外需要的。
 * 它们在映射时会被忽略，不影响上面的字段对应关系。</p>
 */
@Data
@Table("cache_strategy")
public class CacheStrategyEntity implements Serializable {

    /**
     * 命名空间，同时是主键。
     *
     * <p>用业务给的字符串当主键、不用自增 id：namespace 本身唯一，
     * 多一层代理键只会让 {@code WHERE namespace = ?} 多一次回表。</p>
     */
    @Id(keyType = KeyType.None)
    private String namespace;

    /**
     * 用途说明，运维据此判断这个缓存是干什么用的。
     */
    private String description;
    /**
     * 策略版本号，改了配置就递增，便于回溯。
     */
    @Column(version = true)
    private Integer version;
    /**
     * 本地策略：`NONE` / `STATIC` / `DYNAMIC`。
     */
    private String localStrategy;
    /**
     * 本地最大条目数；单位=个。
     */
    private Long localMaxSize;
    /**
     * 本地条目存活时长；单位=秒。
     */
    private Long localTtl;
    /**
     * 本地负副本 TTL 的倍率：本地空值 TTL = `localTtl / 该值`。
     */
    private Integer localNullTtlDivisor;
    /**
     * 版本对账间隔；单位=秒。
     */
    private Long versionCheckInterval;
    /**
     * 版本对账的随机抖动；单位=秒。
     */
    private Long versionJitter;
    /**
     * 对账失败后的重试退避；单位=秒。
     */
    private Long versionRetryBackoff;
    /**
     * 对账时每批取多少个 key 的版本。
     */
    private Integer reconcileBatchSize;
    /**
     * 对账时的分区数。
     */
    private Integer reconcilePartitions;
    /**
     * 升热阈值（QPS）。
     */
    private Long hotThresholdQps;
    /**
     * 降温阈值（QPS）。
     */
    private Long coolQps;
    /**
     * 热度统计窗口；单位=秒。
     */
    private Long hotWindow;
    /**
     * 热度统计窗口切成几片。
     */
    private Integer hotWindowSlices;
    /**
     * 热 key 数量上限。
     */
    private Integer maxHotKeys;
    /**
     * 热 key 同步间隔；单位=秒。
     */
    private Long hotSyncInterval;
    /**
     * 升热后的冷却时长；单位=秒。
     */
    private Long hotCooldown;
    /**
     * 协调模式：本地判定还是全局判定。
     */
    private String coordination;
    /**
     * 热度草图每层的宽度（比特）。
     */
    private Integer sketchWidthBits;
    /**
     * 热度草图的层数。
     */
    private Integer sketchDepth;
    /**
     * 热度上报的分区数。
     */
    private Integer hotReportPartitions;
    /**
     * 热度上报的单批上限。
     */
    private Integer hotReportBatchMax;
    /**
     * 热 key 候选队列容量。
     */
    private Integer candidateCapacity;
    /**
     * 全局热度统计窗口；单位=秒。
     */
    private Long globalWindow;
    /**
     * 全局升热阈值（QPS）。
     */
    private Long globalHotQps;
    /**
     * 全局降温阈值（QPS）。
     */
    private Long globalCoolQps;
    /**
     * 全局判定降温需要连续命中的窗口数。
     */
    private Integer globalDemoteWindows;
    /**
     * 全局判定过期需要连续未更新的窗口数。
     */
    private Integer globalStaleWindows;
    /**
     * 全局判定时的客户端数量估算。
     */
    private Integer globalClientEstimate;
    /**
     * 中央值存活时长；单位=秒。
     */
    private Long centralTtl;
    /**
     * 中央负副本存活时长；单位=秒。
     */
    private Long centralNullTtl;
    /**
     * 中央 TTL 抖动比例（0 ~ 0.5）。
     */
    private Double centralTtlJitter;
    /**
     * 中央不可用时是否降级放行。
     */
    private Boolean failOpen;
    /**
     * 是否允许无过期（ttl 为 0 表示永不过期）。
     */
    private Boolean allowNoExpiry;

    // ------------------------------------------------------------------ 运维字段

    /**
     * 关掉后该 namespace 回落到默认策略——留一条"出问题先关掉"的退路。
     */
    private Boolean enabled;

    /**
     * 最后一次修改时间。
     */
    private java.time.LocalDateTime updatedAt;
}
