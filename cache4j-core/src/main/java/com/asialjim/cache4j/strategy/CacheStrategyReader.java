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

import com.asialjim.cache4j.Cache4j;
import com.asialjim.cache4j.key.StringKeyEncoder;
import com.asialjim.cache4j.level.Cache4jImpl;
import com.asialjim.cache4j.level.CentralCache4j;
import com.asialjim.cache4j.level.DynamicLocalCache4j;
import com.asialjim.cache4j.level.StaticLocalCache4j;
import lombok.extern.slf4j.Slf4j;

/**
 * 策略的统一读取入口，带自举缓存。
 *
 * <p>上层（本地缓存、中央缓存、Spring 管理器）都通过这里拿策略，
 * 而不是各自去问 {@link CacheStrategyDataSource}。中间加一层缓存的原因很实际：
 * 判定副本新鲜度、算 TTL、看热点阈值，一次请求里策略会被问到好几次，
 * 每次都回源等于把数据库放在读路径上。</p>
 *
 * <h2>自举缓存存的是属性，不是 CacheStrategy</h2>
 * <p>这个缓存自身也是一个 cache4j 实例，namespace 是 {@code _stg_}。
 * 它的值类型必须是 {@link CacheStrategyProperty}——普通 POJO 能安全落中央；
 * 换成 {@code CacheStrategy}（record + {@code Supplier}）会写出 lambda 类名，
 * 重启后反序列化失败、failOpen，<b>整个策略缓存失效</b>。</p>
 *
 * <p>{@link #namespaceOf} 每次都从属性现算 {@code cacheStrategy()}：
 * 缓存的是"配置"，不是"由配置生成的对象"。</p>
 */
@Slf4j
public class CacheStrategyReader {
    /**
     * 数据源
     */
    private final CacheStrategyDataSource dataSource;

    /**
     * 策略自举缓存。
     *
     * <p>值类型是 {@link CacheStrategyProperty} 而不是 {@link CacheStrategy}：
     * 前者是普通 POJO，能安全落中央；后者是 record + {@code Supplier}，
     * 写进 Redis 只会得到一串 lambda 类名，重启后再也读不回来。</p>
     */
    private final Cache4j<String, CacheStrategyProperty> cacheStrategyCache;

    public CacheStrategyReader(CacheStrategyDataSource dataSource,
                               StaticLocalCache4j.Provider staticLocalCacheProvider,
                               DynamicLocalCache4j.Provider dynamicLocalCacheProvider,
                               CentralCache4j.Provider centralCacheProvider) {
        this.dataSource = dataSource;

        this.cacheStrategyCache = new Cache4jImpl<>(
                CacheStrategyProperty.selfCacheStrategy,
                StringKeyEncoder.INSTANCE,
                staticLocalCacheProvider,
                dynamicLocalCacheProvider,
                centralCacheProvider
        );
    }

    /**
     * 取一个命名空间的运行时策略。
     *
     * <p>每次都从缓存的属性现算 {@code cacheStrategy()}，而不是缓存算好的策略对象：
     * 缓存的应该是"配置"，不是"由配置生成的东西"。后者带 {@code Supplier}，
     * 一旦被写进中央就再也还原不回来。</p>
     *
     * @param namespace 命名空间
     * @return 运行时策略
     */
    public CacheStrategy namespaceOf(String namespace) {
        return propertyOf(namespace).cacheStrategy();
    }

    /**
     * 查一个命名空间的策略属性。
     *
     * @param namespace 命名空间
     * @return 策略属性
     */
    public CacheStrategyProperty propertyOf(String namespace) {
        return this.cacheStrategyCache.get(namespace, () -> {
            log.debug("[{}]-{}-{}", "策略读取器", "读取策略", "自举缓存未命中，回源数据源 namespace=" + namespace);
            return this.dataSource.propertyOf(namespace);
        });
    }


    /**
     * 必要情况下，注册缓存侧录到中央缓存
     */
    /**
     * 登记一份策略声明，已存在则不动。
     *
     * <p>"已存在就不覆盖"是刻意的：启动扫枚举时会走这条路，如果直接覆盖，
     * 每次发版都会把运维在库里调过的参数打回代码里的默认值。</p>
     *
     * @param property 策略属性
     */
    public void registerIfAbsent(CacheStrategyProperty property) {
        log.debug("[{}]-{}-{}", "策略读取器", "注册策略", "namespace=" + property.getNamespace()
                + " localStrategy=" + property.getLocalStrategy());
        this.dataSource.registerIfAbsent(property);
    }


}
