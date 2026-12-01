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

import com.asialjim.cache4j.mapping.CacheStrategyConverter;
import com.asialjim.cache4j.mapper.CacheStrategyMapper;
import com.asialjim.cache4j.po.CacheStrategyEntity;
import com.mybatisflex.core.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 把缓存策略放到数据库里的 {@link CacheStrategyDataSource}。
 *
 * <h2>为什么值得这么做</h2>
 * <p>枚举声明（{@code CacheBlock}）适合"策略跟着代码走"——改了要发版。
 * 但有一类调整不该等发版：某个 namespace 的高峰期来了要调升热阈值、
 * 某个 namespace 出问题要临时关掉本地缓存、新上线的 namespace 要压一压容量。</p>
 *
 * <p>这类调整交给数据库：不用发版，改一行就够。</p>
 *
 * <p><b>生效时机要说清楚</b>：{@code Cache4jCacheManager} 对每个 namespace 只在第一次
 * {@code getCache} 时问一次策略，之后复用同一个 {@code Cache} 实例。所以改库的作用是
 * "下次启动生效"——不是"改完立刻生效"。要做到热生效得让管理器丢掉已建的
 * {@code Cache} 实例，那是管理器的事，不是数据源的事。</p>
 *
 * <h2>与枚举声明的关系</h2>
 * <p>两者不冲突。库里<b>有</b>该 namespace 就用库里的；<b>没有</b>就回落到
 * {@link CacheBlockTranslator} 的默认翻译——也就是枚举声明的结果。
 * 所以新增 namespace 时先写枚举（保证代码里有声明），再按需往库里补调优参数。</p>
 *
 * <h2>字段映射</h2>
 * <p>实体与 {@code CacheStrategyProperty} 字段一对一，转换交给 MapStruct 生成的
 * {@link CacheStrategyConverter}。这里<b>不做任何单位换算</b>——两边都是秒。</p>
 *
 * <h2>为什么不做进程内缓存</h2>
 * <p>查询频率等于"namespace 数量"，不是"请求数量"，所以没有必要再加一层缓存——
 * 加了只会让"改库要重启"变成"改库要重启，而且还得等本地缓存过期"，更难说清楚。</p>
 */
@Slf4j
public class DatabaseCacheStrategyDataSource implements CacheStrategyDataSource {

    private final CacheStrategyMapper mapper;
    private final CacheStrategyConverter converter;

    public DatabaseCacheStrategyDataSource(CacheStrategyMapper mapper, CacheStrategyConverter converter) {
        this.mapper = mapper;
        this.converter = converter;
    }

    /**
     * 查一个 namespace 的策略属性。
     *
     * <p>返回属性而不是 {@link CacheStrategy}：属性是普通 POJO，可以被
     * {@code CacheStrategyReader} 的自举缓存安全地写进中央；{@code CacheStrategy}
     * 是 record + {@code Supplier}，出了本进程就还原不回来。</p>
     *
     * @param namespace 命名空间
     * @return 策略属性；库里没有或已禁用时返回默认翻译
     */
    @Override
    public CacheStrategyProperty propertyOf(String namespace) {
        CacheStrategyEntity entity = load(namespace);
        if (entity == null || Boolean.FALSE.equals(entity.getEnabled())) {
            // 与 CacheStrategyDataSource.Default 行为一致：回落到枚举/默认翻译
            return CacheBlockTranslator.INSTANCE.translate(namespace);
        }
        // 库里只落业务需要的调优字段；缺的（或新加列的旧数据）由默认翻译补齐，
        // 这样加字段不需要回填历史数据。
        return mergeWithDefault(namespace, converter.toProperty(entity));
    }

    /**
     * 登记一个策略，已存在则不动。
     *
     * <p>"已存在则不动"是刻意的：这个方法会在启动扫描枚举时被调用，
     * 若直接覆盖，每次发版都会把运维改过的调优参数打回默认值。</p>
     *
     * @param property 策略
     */
    @Override
    public void registerIfAbsent(CacheStrategyProperty property) {
        String namespace = property.getNamespace();
        if (load(namespace) != null) {
            log.debug("[{}-{}]-{}-{}", "缓存策略仓库", "注册", "已存在跳过", namespace);
            return;
        }
        CacheStrategyEntity entity = converter.toEntity(property);
        entity.setEnabled(Boolean.TRUE);
        entity.setUpdatedAt(LocalDateTime.now());
        mapper.insert(entity);
        log.debug("[{}-{}]-{}-{}", "缓存策略仓库", "注册", "已写入", namespace);
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 按命名空间取一行。
     */
    /**
     * 按命名空间取一行策略配置。
     *
     * <p>不做进程内缓存：本方法只在该 namespace <b>第一次</b>被问到时调用一次
     * （上层 {@code CacheStrategyReader} 有自举缓存），查询频率等于 namespace 数量，
     * 不是请求数量。再加一层缓存只会让"改库要重启"变成"改库要重启而且还要等本地过期"。</p>
     *
     * @param namespace 命名空间
     * @return 库里那一行；没有返回 {@code null}
     */
    private CacheStrategyEntity load(String namespace) {
        return this.mapper.selectOneById(namespace);
    }

    /**
     * 用默认翻译铺底，再拿库里的非空值覆盖。
     *
     * <p>直接返回库里的行是不行的：{@code CacheStrategy} 的字段全是 {@code Supplier}，
     * 只要有一个 {@code null}，用到它的地方就会 NPE。所以缺的字段必须有兜底。</p>
     */
    private CacheStrategyProperty mergeWithDefault(String namespace, CacheStrategyProperty stored) {
        CacheStrategyProperty defaults = CacheBlockTranslator.INSTANCE.translate(
                namespace, stored.getDescription(), stored.getLocalStrategy());

        // 库里的行是完整的一条记录，但历史上加的列在旧数据里是 null，
        // 所以只覆盖非 null 值，其余保留默认。
        if (Objects.nonNull(stored.getVersion())) defaults.setVersion(stored.getVersion());
        if (Objects.nonNull(stored.getLocalMaxSize())) defaults.setLocalMaxSize(stored.getLocalMaxSize());
        if (Objects.nonNull(stored.getLocalTtl())) defaults.setLocalTtl(stored.getLocalTtl());
        if (Objects.nonNull(stored.getLocalNullTtlDivisor())) defaults.setLocalNullTtlDivisor(stored.getLocalNullTtlDivisor());
        if (Objects.nonNull(stored.getVersionCheckInterval())) defaults.setVersionCheckInterval(stored.getVersionCheckInterval());
        if (Objects.nonNull(stored.getVersionJitter())) defaults.setVersionJitter(stored.getVersionJitter());
        if (Objects.nonNull(stored.getVersionRetryBackoff())) defaults.setVersionRetryBackoff(stored.getVersionRetryBackoff());
        if (Objects.nonNull(stored.getReconcileBatchSize())) defaults.setReconcileBatchSize(stored.getReconcileBatchSize());
        if (Objects.nonNull(stored.getReconcilePartitions())) defaults.setReconcilePartitions(stored.getReconcilePartitions());
        if (Objects.nonNull(stored.getHotThresholdQps())) defaults.setHotThresholdQps(stored.getHotThresholdQps());
        if (Objects.nonNull(stored.getCoolQps())) defaults.setCoolQps(stored.getCoolQps());
        if (Objects.nonNull(stored.getHotWindow())) defaults.setHotWindow(stored.getHotWindow());
        if (Objects.nonNull(stored.getHotWindowSlices())) defaults.setHotWindowSlices(stored.getHotWindowSlices());
        if (Objects.nonNull(stored.getMaxHotKeys())) defaults.setMaxHotKeys(stored.getMaxHotKeys());
        if (Objects.nonNull(stored.getHotSyncInterval())) defaults.setHotSyncInterval(stored.getHotSyncInterval());
        if (Objects.nonNull(stored.getHotCooldown())) defaults.setHotCooldown(stored.getHotCooldown());
        if (Objects.nonNull(stored.getCoordination())) defaults.setCoordination(stored.getCoordination());
        if (Objects.nonNull(stored.getSketchWidthBits())) defaults.setSketchWidthBits(stored.getSketchWidthBits());
        if (Objects.nonNull(stored.getSketchDepth())) defaults.setSketchDepth(stored.getSketchDepth());
        if (Objects.nonNull(stored.getHotReportPartitions())) defaults.setHotReportPartitions(stored.getHotReportPartitions());
        if (Objects.nonNull(stored.getHotReportBatchMax())) defaults.setHotReportBatchMax(stored.getHotReportBatchMax());
        if (Objects.nonNull(stored.getCandidateCapacity())) defaults.setCandidateCapacity(stored.getCandidateCapacity());
        if (Objects.nonNull(stored.getGlobalWindow())) defaults.setGlobalWindow(stored.getGlobalWindow());
        if (Objects.nonNull(stored.getGlobalHotQps())) defaults.setGlobalHotQps(stored.getGlobalHotQps());
        if (Objects.nonNull(stored.getGlobalCoolQps())) defaults.setGlobalCoolQps(stored.getGlobalCoolQps());
        if (Objects.nonNull(stored.getGlobalDemoteWindows())) defaults.setGlobalDemoteWindows(stored.getGlobalDemoteWindows());
        if (Objects.nonNull(stored.getGlobalStaleWindows())) defaults.setGlobalStaleWindows(stored.getGlobalStaleWindows());
        if (Objects.nonNull(stored.getGlobalClientEstimate())) defaults.setGlobalClientEstimate(stored.getGlobalClientEstimate());
        if (Objects.nonNull(stored.getCentralTtl())) defaults.setCentralTtl(stored.getCentralTtl());
        if (Objects.nonNull(stored.getCentralNullTtl())) defaults.setCentralNullTtl(stored.getCentralNullTtl());
        if (Objects.nonNull(stored.getCentralTtlJitter())) defaults.setCentralTtlJitter(stored.getCentralTtlJitter());
        if (Objects.nonNull(stored.getFailOpen())) defaults.setFailOpen(stored.getFailOpen());
        if (Objects.nonNull(stored.getAllowNoExpiry())) defaults.setAllowNoExpiry(stored.getAllowNoExpiry());
        return defaults;
    }
}
