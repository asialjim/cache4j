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

import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.function.Supplier;

/**
 * 策略的来源。
 *
 * <p>框架自己不知道业务有几个 namespace、每个该用什么策略，这些必须由外部给。
 * 本接口就是那个"外部"。</p>
 *
 * <h2>主方法是 propertyOf 而不是 namespaceOf</h2>
 * <p>{@link #propertyOf} 返回可持久化的 {@link CacheStrategyProperty}，
 * {@link #namespaceOf} 由它推导出运行时的 {@link CacheStrategy}。
 * 这个方向是刻意的：策略缓存会把它写进中央，而 {@code CacheStrategy}
 * 带 {@code Supplier} 字段，写出去就还原不回来。</p>
 *
 * <h2>典型实现</h2>
 * <ul>
 *   <li>{@link Default}：纯默认值，不读任何外部存储；</li>
 *   <li>数据库实现：从配置表读，运维改一行即可调整行为，不用发版。</li>
 * </ul>
 */
public interface CacheStrategyDataSource {

    /**
     * 根据命名空间，查询缓存策略
     */
    CacheStrategyProperty propertyOf(String namespace);

    /**
     * 查一个命名空间的策略。
     *
     * <p>默认由 {@link #propertyOf(String)} 推导。之所以把它降成 default，
     * 是因为真正该被缓存的、该落中央的是<b>属性</b>而不是 {@link CacheStrategy}——
     * 后者是字段全为 {@code Supplier} 的 record，跨进程还原不回来。</p>
     *
     * @param namespace 命名空间
     * @return 策略
     */
    default CacheStrategy namespaceOf(String namespace) {
        return propertyOf(namespace).cacheStrategy();
    }

    /**
     * 必要情况下，注册缓存侧录到中央缓存
     */
    void registerIfAbsent(CacheStrategyProperty property);

    /**
     * 分页查询
     */
    CacheStrategyPageView pageOf(int page, int size, String namespace, String description);

    /**
     * 修改
     */
    CacheStrategyProperty modify(CacheStrategyProperty property);

    //...   其他方法


    @Slf4j
    class Default implements CacheStrategyDataSource{
        public static final CacheStrategyDataSource INSTANCE = new Default();
        public static final Supplier<CacheStrategyDataSource> DATA_SOURCE_SUPPLIER = () -> INSTANCE;

        @Override
        public CacheStrategyProperty propertyOf(String namespace) {
            return CacheBlockTranslator.INSTANCE.translate(namespace);
        }

        @Override
        public void registerIfAbsent(CacheStrategyProperty property) {
            log.warn("[{}]-{}-{}","Cache4jSpring装配","缓存策略注册","未提供缓存策略仓库数据源");
        }

        @Override
        public CacheStrategyPageView pageOf(int page, int size, String namespace, String description) {
            return new CacheStrategyPageView(1,10,0,0, List.of());
        }

        @Override
        public CacheStrategyProperty modify(CacheStrategyProperty property) {
            return property;
        }

    }
}
