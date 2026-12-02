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

import com.asialjim.cache4j.mapstruct.CacheStrategyConverter;
import com.asialjim.cache4j.po.CacheStrategyEntity;
import com.asialjim.cache4j.service.mapper.CacheStrategyMapperService;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryChain;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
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
@RequiredArgsConstructor
public class DatabaseCacheStrategyDataSource implements CacheStrategyDataSource {
    private final CacheStrategyMapperService mapper;
    private final CacheStrategyConverter converter;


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
        mapper.save(entity);
        log.debug("[{}-{}]-{}-{}", "缓存策略仓库", "注册", "已写入", namespace);
    }

    /**
     * 分页查询策略，供管理界面用。
     *
     * <p>两个过滤条件都按"包含"匹配、都可为空。空条件不拼进 {@code WHERE}——
     * 用 {@code LIKE '%%'} 匹配全部虽然结果一样，但会让数据库放弃走索引的判断。</p>
     *
     * <p>返回值里的 {@code value} 是**属性对象**而不是视图：分页接口只负责把数据取出来，
     * 展示成什么样由调用方（管理端）决定。</p>
     *
     * @param page        页码，从 1 开始
     * @param size        每页条数
     * @param namespace   命名空间过滤，可为空
     * @param description 用途说明过滤，可为空
     * @return 分页结果
     */
    @Override
    public CacheStrategyPageView pageOf(int page, int size, String namespace, String description) {
        QueryChain<CacheStrategyEntity> chain = this.mapper.queryChain();
        if (StringUtils.isNotBlank(namespace))
            chain.like(CacheStrategyEntity::getNamespace, namespace);
        if (StringUtils.isNotBlank(description))
            chain.like(CacheStrategyEntity::getDescription, description);
        chain.orderBy(CacheStrategyEntity::getNamespace);
        Page<CacheStrategyEntity> result = chain.page(Page.of(page, size));

        List<CacheStrategyProperty> values = result.getRecords().stream().map(converter::toProperty).toList();
        // MyBatis-Flex 的 Page 四个取值都是 long，视图模型用 int——显式收窄，
        // 页码/条数/总页数不存在超出 int 的场景
        return new CacheStrategyPageView(
                (int) result.getPageNumber(),
                (int) result.getPageSize(),
                (int) result.getTotalRow(),
                (int) result.getTotalPage(),
                values
        );
    }

    /**
     * 修改一条已有策略。
     *
     * <p>只做更新、不做插入：策略"存不存在"由枚举声明决定，管理界面只调整已有条目的参数。
     * 传进来一个库里没有的 namespace 会返回 {@code null}，由上层决定怎么提示。</p>
     *
     * <p><b>调用方必须递增 {@code version}</b>——本地缓存的容量与 TTL 是容器创建时定死的，
     * 只有 version 变化才触发存储重建。这一层不做自动递增，因为"改了什么、为什么改"
     * 应该由人确认，而不是被框架悄悄处理掉。</p>
     *
     * @param property 新的策略属性
     * @return 更新后的策略；目标不存在返回 {@code null}
     */
    @Override
    public CacheStrategyProperty modify(CacheStrategyProperty property) {
        String namespace = property.getNamespace();
        CacheStrategyEntity existing = load(namespace);
        if (existing == null) {
            log.warn("[{}-{}]-{}-{}", "缓存策略仓库", "修改", "目标不存在", namespace);
            return null;
        }
        CacheStrategyEntity entity = converter.toEntity(property);
        entity.setEnabled(existing.getEnabled());
        entity.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(entity);
        //noinspection LoggingSimilarMessage
        log.debug("[{}-{}]-{}-{}", "缓存策略仓库", "修改", "已更新", namespace + " version=" + property.getVersion());
        return converter.toProperty(entity);
    }

    // ------------------------------------------------------------------ 内部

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
        return this.mapper.getById(namespace);
    }

    /**
     * 用默认翻译铺底，再拿库里的非空值覆盖。
     *
     * <p>直接返回库里的行是不行的：{@code CacheStrategy} 的字段全是 {@code Supplier}，
     * 只要有一个 {@code null}，用到它的地方就会 NPE。所以缺的字段必须有兜底。</p>
     */
    private CacheStrategyProperty mergeWithDefault(String namespace, CacheStrategyProperty stored) {
        CacheStrategyProperty defaults = CacheBlockTranslator.INSTANCE.translate(namespace, stored.getDescription(), stored.getLocalStrategy());

        // 库里的行是完整的一条记录，但历史上加的列在旧数据里是 null，
        // 所以只覆盖非 null 值，其余保留默认。
        if (Objects.nonNull(stored.getVersion())) defaults.setVersion(stored.getVersion());
        if (Objects.nonNull(stored.getLocalMaxSize())) defaults.setLocalMaxSize(stored.getLocalMaxSize());
        if (Objects.nonNull(stored.getLocalTtl())) defaults.setLocalTtl(stored.getLocalTtl());
        if (Objects.nonNull(stored.getLocalNullTtlDivisor())) defaults.setLocalNullTtlDivisor(stored.getLocalNullTtlDivisor());
        if (Objects.nonNull(stored.getVersionCheckInterval()))
            defaults.setVersionCheckInterval(stored.getVersionCheckInterval());
        if (Objects.nonNull(stored.getVersionJitter())) defaults.setVersionJitter(stored.getVersionJitter());
        if (Objects.nonNull(stored.getVersionRetryBackoff()))
            defaults.setVersionRetryBackoff(stored.getVersionRetryBackoff());
        if (Objects.nonNull(stored.getReconcileBatchSize()))
            defaults.setReconcileBatchSize(stored.getReconcileBatchSize());
        if (Objects.nonNull(stored.getReconcilePartitions()))
            defaults.setReconcilePartitions(stored.getReconcilePartitions());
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
        if (Objects.nonNull(stored.getHotReportPartitions()))
            defaults.setHotReportPartitions(stored.getHotReportPartitions());
        if (Objects.nonNull(stored.getHotReportBatchMax()))
            defaults.setHotReportBatchMax(stored.getHotReportBatchMax());
        if (Objects.nonNull(stored.getCandidateCapacity()))
            defaults.setCandidateCapacity(stored.getCandidateCapacity());
        if (Objects.nonNull(stored.getGlobalWindow())) defaults.setGlobalWindow(stored.getGlobalWindow());
        if (Objects.nonNull(stored.getGlobalHotQps())) defaults.setGlobalHotQps(stored.getGlobalHotQps());
        if (Objects.nonNull(stored.getGlobalCoolQps())) defaults.setGlobalCoolQps(stored.getGlobalCoolQps());
        if (Objects.nonNull(stored.getGlobalDemoteWindows()))
            defaults.setGlobalDemoteWindows(stored.getGlobalDemoteWindows());
        if (Objects.nonNull(stored.getGlobalStaleWindows()))
            defaults.setGlobalStaleWindows(stored.getGlobalStaleWindows());
        if (Objects.nonNull(stored.getGlobalClientEstimate()))
            defaults.setGlobalClientEstimate(stored.getGlobalClientEstimate());
        if (Objects.nonNull(stored.getCentralTtl())) defaults.setCentralTtl(stored.getCentralTtl());
        if (Objects.nonNull(stored.getCentralNullTtl())) defaults.setCentralNullTtl(stored.getCentralNullTtl());
        if (Objects.nonNull(stored.getCentralTtlJitter())) defaults.setCentralTtlJitter(stored.getCentralTtlJitter());
        if (Objects.nonNull(stored.getFailOpen())) defaults.setFailOpen(stored.getFailOpen());
        if (Objects.nonNull(stored.getAllowNoExpiry())) defaults.setAllowNoExpiry(stored.getAllowNoExpiry());
        return defaults;
    }
}
