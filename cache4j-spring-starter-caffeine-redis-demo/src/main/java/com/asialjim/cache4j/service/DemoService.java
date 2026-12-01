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

package com.asialjim.cache4j.service;

import com.asialjim.cache4j.mapper.DynamicBaseMapper;
import com.asialjim.cache4j.mapper.NoneBaseMapper;
import com.asialjim.cache4j.mapper.StaticBaseMapper;
import com.asialjim.cache4j.po.DynamicEntry;
import com.asialjim.cache4j.po.NoneEntry;
import com.asialjim.cache4j.po.StaticEntry;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 演示三种本地策略下的缓存行为。
 *
 * <p>三个查询方法除了 {@code cacheNames} 之外写法完全相同——策略差异藏在声明里，
 * 业务代码不需要为"要不要做热点判定"分心。</p>
 */
@Service
public class DemoService {

    /**
     * 记录数据库查询次数，用来证明缓存真的挡住了调用。
     *
     * <p>必须是 <b>static</b>：Spring 用 CGLIB 代理带 {@code @Cacheable} 的类时
     * 不调用构造器，代理对象上的实例字段是 {@code null}。写成实例字段的话，
     * 计数器会安静地失效——接口一直返回 0，看起来像"从没回源"。</p>
     */
    private static final AtomicInteger QUERY_COUNT = new AtomicInteger();

    private final StaticBaseMapper staticMapper;
    private final DynamicBaseMapper dynamicMapper;
    private final NoneBaseMapper noneMapper;

    public DemoService(StaticBaseMapper staticMapper,
                       DynamicBaseMapper dynamicMapper,
                       NoneBaseMapper noneMapper) {
        this.staticMapper = staticMapper;
        this.dynamicMapper = dynamicMapper;
        this.noneMapper = noneMapper;
    }

    // ------------------------------------------------------------------ 读：三种策略

    /**
     * STATIC：本地全量缓存。第二次读不再碰中央，也不碰数据库。
     *
     * @param id 主键
     * @return 实体
     */
    @Cacheable(cacheNames = "demo:static", key = "#id")
    public StaticEntry staticById(Long id) {
        QUERY_COUNT.incrementAndGet();
        return staticMapper.selectOneById(id);
    }

    /**
     * DYNAMIC：只有热点进本地。冷 key 每次都去中央，中央也没有才回源。
     *
     * <p>热点判定由访问频次驱动：读够次数（默认 50 QPS × 窗口秒数）才升热，
     * 升热后本地才有副本。</p>
     *
     * @param id 主键
     * @return 实体
     */
    @Cacheable(cacheNames = "demo:dynamic", key = "#id")
    public DynamicEntry dynamicById(Long id) {
        QUERY_COUNT.incrementAndGet();
        return dynamicMapper.selectOneById(id);
    }

    /**
     * NONE：本地不缓存，每次读都到中央。
     *
     * <p>它的价值在于"降级开关"：某个 namespace 出问题时把它切成 NONE，
     * 各节点立刻停止使用本地副本，全部回落到中央。</p>
     *
     * @param id 主键
     * @return 实体
     */
    @Cacheable(cacheNames = "demo:none", key = "#id")
    public NoneEntry noneById(Long id) {
        QUERY_COUNT.incrementAndGet();
        return noneMapper.selectOneById(id);
    }

    // ------------------------------------------------------------------ 写

    /**
     * 写穿：更新数据库后同步刷新缓存。
     *
     * <p>{@code @CachePut} 与 {@code @Cacheable} 的差别是它<b>总会</b>执行方法体，
     * 并用返回值覆盖缓存——适合"改完立刻要知道新值"的场景。</p>
     *
     * @param id      主键
     * @param name    新名字
     * @param payload 新内容
     * @return 更新后的实体
     */
    @Transactional
    @CachePut(cacheNames = "demo:static", key = "#id")
    public StaticEntry updateStatic(Long id, String name, String payload) {
        StaticEntry entry = staticMapper.selectOneById(id);
        if (entry == null) {
            return null;
        }
        entry.setName(name);
        entry.setPayload(payload);
        staticMapper.update(entry);
        return entry;
    }

    /**
     * 单条失效：改完之后让缓存过期，下一次读重新回源。
     *
     * @param id 主键
     */
    @CacheEvict(cacheNames = "demo:dynamic", key = "#id")
    public void evictDynamic(Long id) {
        // 业务上的删除放这里
    }

    /**
     * 清空整个 namespace。
     *
     * <p>不给 {@code key} 就是全量清空——等价于 {@code DELETE FROM table}（不带 WHERE）。
     * 批量导入、配置变更后整块刷新都用它。<b>影响面是整个 namespace，不可撤回。</b></p>
     */
    @CacheEvict(cacheNames = "demo:static", allEntries = true)
    public void evictAllStatic() {
        // 无参数：清空 demo:static 下的全部条目
    }

    // ------------------------------------------------------------------ 辅助

    /**
     * 造一批演示数据。
     *
     * @param size 数量
     * @return 生成条数
     */
    @Transactional
    public int seed(int size) {
        for (int i = 0; i < size; i++) {
            LocalDateTime now = LocalDateTime.now();

            StaticEntry staticEntry = new StaticEntry();
            staticEntry.setName("static-" + i);
            staticEntry.setPayload("payload-" + i);
            staticEntry.setCreatedAt(now);
            staticMapper.insert(staticEntry);

            DynamicEntry dynamicEntry = new DynamicEntry();
            dynamicEntry.setName("dynamic-" + i);
            dynamicEntry.setPayload("payload-" + i);
            dynamicEntry.setCreatedAt(now);
            dynamicMapper.insert(dynamicEntry);

            NoneEntry noneEntry = new NoneEntry();
            noneEntry.setName("none-" + i);
            noneEntry.setPayload("payload-" + i);
            noneEntry.setCreatedAt(now);
            noneMapper.insert(noneEntry);
        }
        return size;
    }

    /**
     * @return 累计数据库查询次数
     */
    /**
     * 累计回源次数，用来证明缓存真的挡住了调用。
     *
     * @return 自上次重置以来的回源次数
     */
    public int queryCount() {
        return QUERY_COUNT.get();
    }

    /**
     * 重置计数器，便于分段观察。
     */
    /**
     * 清零回源计数，便于分段观察不同策略的行为。
     */
    public void resetQueryCount() {
        QUERY_COUNT.set(0);
    }

    /**
     * @return 静态表全部数据（不走缓存，用于对拍）
     */
    /**
     * 直接查全表，<b>不走缓存</b>。
     *
     * <p>用于与缓存读到的结果对拍：两边不一致就说明缓存里的副本过期了。</p>
     *
     * @return 静态表全部数据
     */
    public List<StaticEntry> allStatic() {
        return staticMapper.selectAll();
    }
}
