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

package com.asialjim.cache4j.spring.starter;

import com.asialjim.cache4j.Cache4jHotKeyDetector;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.central.UnUsableCentralHotKeyDetector4j;
import com.asialjim.cache4j.central.UnUsableCentralKeyVersionDetector4j;
import com.asialjim.cache4j.level.DynamicLocalCache4j;
import com.asialjim.cache4j.level.StaticLocalCache4j;
import com.asialjim.cache4j.local.caffeine.CaffeineDynamicLocalCache4j;
import com.asialjim.cache4j.local.caffeine.CaffeineStaticLocalCache4j;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@code Caffeine + Redis} 组合的默认装配。
 *
 * <h2>这个 starter 解决什么</h2>
 * <p>引入 {@code cache4j-spring-starter-caffeine-redis} 一个依赖，就同时得到：</p>
 * <ul>
 *   <li><strong>本地缓存</strong>：Caffeine（{@code cache4j-local-caffeine}）；</li>
 *   <li><strong>中央缓存</strong>：Redis（{@code cache4j-spring-redis}）；</li>
 *   <li><strong>Spring 集成</strong>：{@code @Cacheable} 等注解（{@code cache4j-spring}）。</li>
 * </ul>
 *
 * <h2>它只补一件东西</h2>
 * <p>{@code cache4j-spring-redis} 已经把中央侧的三个零件放进容器了
 * （`CentralCache4j.Provider`、版本探测器、热度探测器）。
 * 缺的是本地侧的两个 Provider——{@code cache4j-local-caffeine} 里没有提供静态工厂，
 * 所以在这里补上。</p>
 *
 * <p>这两个 bean 一进容器，{@code Cache4jSpring.cacheStrategyReader} 里的
 * {@code getIfAvailable(DefaultStaticLocalCache4j::provider...)} 就会取到 Caffeine 版，
 * 默认的内存实现自动让位。<strong>装配链一行不用改</strong>。</p>
 *
 * <h2>前提</h2>
 * <p>容器里需要有 {@code RedisTemplate<String, Object>}（已配好 ConnectionFactory 与
 * valueSerializer）——见 {@code Cache4jSpringRedisConfiguration} 的说明。
 * 用一个 {@code RedisTemplate<String, User>} 是匹配不上的：通用缓存无法假定值类型。</p>
 *
 * @author Asial Jim
 */
@Slf4j
@Configuration
public class Cache4jCaffeineRedisStarterConfiguration {

    /**
     * 静态本地缓存：Caffeine 版。
     *
     * <p>STATIC 策略下本地存全量，读和写都落本地。</p>
     *
     * @param keyVersionDetectorProvider 中央版本探测器（由 {@code cache4j-spring-redis} 提供）
     * @return 工厂
     */
    @Bean
    public StaticLocalCache4j.Provider staticLocalCacheProvider(
            ObjectProvider<Cache4jKeyVersionDetector> keyVersionDetectorProvider
    ) {
        log.debug("[{}]-{}-{}", "CaffeineStarter", "装配", "静态本地缓存使用 Caffeine");
        Cache4jKeyVersionDetector keyVersionDetector = keyVersionDetectorProvider.getIfAvailable(UnUsableCentralKeyVersionDetector4j::new);
        return CaffeineStaticLocalCache4j.provider(keyVersionDetector);
    }

    /**
     * 动态本地缓存：Caffeine 版。
     *
     * <p>DYNAMIC 策略下只有热点 key 进本地，本地副本只由读路径回填。</p>
     *
     * @return 工厂
     */
    @Bean
    public DynamicLocalCache4j.Provider dynamicLocalCacheProvider(
            ObjectProvider<Cache4jKeyVersionDetector> keyVersionDetectorProvider,
            ObjectProvider<Cache4jHotKeyDetector> hotKeyDetectorProvider
    ) {
        log.debug("[{}]-{}-{}", "CaffeineStarter", "装配", "动态本地缓存使用 Caffeine");

        Cache4jHotKeyDetector hotKeyDetector = hotKeyDetectorProvider.getIfAvailable(UnUsableCentralHotKeyDetector4j::new);
        Cache4jKeyVersionDetector keyVersionDetector = keyVersionDetectorProvider.getIfAvailable(UnUsableCentralKeyVersionDetector4j::new);
        return CaffeineDynamicLocalCache4j.provider(keyVersionDetector, hotKeyDetector);
    }
}
