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

package com.asialjim.cache4j;

import com.asialjim.cache4j.central.UnUsableCentralCache4j;
import com.asialjim.cache4j.central.UnUsableCentralHotKeyDetector4j;
import com.asialjim.cache4j.central.UnUsableCentralKeyVersionDetector4j;
import com.asialjim.cache4j.key.StringKeyEncoder;
import com.asialjim.cache4j.level.CentralCache4j;
import com.asialjim.cache4j.level.DynamicLocalCache4j;
import com.asialjim.cache4j.level.StaticLocalCache4j;
import com.asialjim.cache4j.local.DefaultDynamicLocalCache4j;
import com.asialjim.cache4j.local.DefaultStaticLocalCache4j;
import com.asialjim.cache4j.spring.Cache4jBlockRegister;
import com.asialjim.cache4j.spring.Cache4jCacheManager;
import com.asialjim.cache4j.spring.Cache4jKeyGenerator;
import com.asialjim.cache4j.strategy.CacheStrategyCache;
import com.asialjim.cache4j.strategy.CacheStrategyDataSource;
import com.asialjim.cache4j.strategy.CacheStrategyReader;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.KeyGenerator;
import org.springframework.context.annotation.*;

/**
 * cache4j 的 Spring 集成入口。
 *
 * <h2>两种触发方式，语义完全一致</h2>
 * <pre>{@code
 * // 注解配置
 * @Configuration
 * @Import(Cache4jSpring.class)
 * class AppConfig { }
 *
 * // XML 配置
 * <cache4j:annotation-driven/>
 * }</pre>
 *
 * <h2>它只做一件事：触发 {@code CacheBlock} 声明扫描</h2>
 * <p>扫描实现 {@code CacheBlock} 的枚举、翻译成策略、注册进 {@code CacheStrategyReader}。
 * 这件事不需要任何业务决策，所以适合自动完成。</p>
 *
 * <p><strong>不装配缓存管理器。</strong> {@code CacheManager} 依赖"本地用什么缓存、中央连哪里、
 * 策略从哪读"——这些全是业务决策，由使用方用 {@code @Bean} 声明：</p>
 * <pre>{@code
 * @Bean
 * CacheManager cacheManager(CacheStrategyReader reader,
 *                           KeyEncoder encoder,
 *                           StaticLocalCache4j.Provider localStatic,
 *                           DynamicLocalCache4j.Provider localDynamic,
 *                           CentralCache4j.Provider central) {
 *     return new Cache4jCacheManager(encoder, reader, localStatic, localDynamic, central);
 * }
 * }</pre>
 *
 * <p>之所以不走"扫 {@code @Component} 自动注册"：那要求本模块猜出上面这些依赖，
 * 猜不到就注入失败、容器起不来。让使用方显式声明，失败了也是一眼看得懂的错误。</p>
 *
 * @author Asial Jim
 */
@Slf4j
@Configuration
@ComponentScan
@EnableCaching
@Import(Cache4jBlockRegister.class)
public class Cache4jSpring {

    @Bean
    @Primary
    public CacheStrategyCache cacheStrategyCache(
            ObjectProvider<StaticLocalCache4j.Provider> staticLocalCacheProviderProvider,
            ObjectProvider<DynamicLocalCache4j.Provider> dynamicLocalCacheProviderProvider,
            ObjectProvider<CentralCache4j.Provider> centralCacheProviderProvider,
            ObjectProvider<Cache4jKeyVersionDetector> keyVersionDetectorProvider,
            ObjectProvider<Cache4jHotKeyDetector> hotKeyDetectorProvider
    ) {
        Providers providers = resolveProviders(
                staticLocalCacheProviderProvider,
                dynamicLocalCacheProviderProvider,
                centralCacheProviderProvider,
                keyVersionDetectorProvider,
                hotKeyDetectorProvider
        );

        return new CacheStrategyCache(
                providers.staticProvider(),
                providers.dynamicProvider(),
                providers.centralProvider()
        );
    }

    @Bean
    @Primary
    public CacheStrategyReader cacheStrategyReader(
            ObjectProvider<CacheStrategyDataSource> dataSourceProvider,
            CacheStrategyCache cacheStrategyCache
    ) {
        return new CacheStrategyReader(
                dataSourceProvider.getIfAvailable(CacheStrategyDataSource.Default.DATA_SOURCE_SUPPLIER),
                cacheStrategyCache
        );
    }

    @Bean
    @Primary
    public CacheManager cacheManager(
            CacheStrategyReader cacheStrategyReader,
            ObjectProvider<KeyEncoder> keyEncoderProvider,
            ObjectProvider<StaticLocalCache4j.Provider> staticLocalCacheProviderProvider,
            ObjectProvider<DynamicLocalCache4j.Provider> dynamicLocalCacheProviderProvider,
            ObjectProvider<CentralCache4j.Provider> centralCacheProviderProvider,
            ObjectProvider<Cache4jKeyVersionDetector> keyVersionDetectorProvider,
            ObjectProvider<Cache4jHotKeyDetector> hotKeyDetectorProvider
    ) {
        Providers providers = resolveProviders(
                staticLocalCacheProviderProvider,
                dynamicLocalCacheProviderProvider,
                centralCacheProviderProvider,
                keyVersionDetectorProvider,
                hotKeyDetectorProvider
        );

        return new Cache4jCacheManager(
                // StringKeyEncoder 是无状态单例，用它而不是每次 new 一个
                keyEncoderProvider.getIfAvailable(() -> StringKeyEncoder.INSTANCE),
                cacheStrategyReader,
                providers.staticProvider(),
                providers.dynamicProvider(),
                providers.centralProvider());
    }

    @Bean
    @Primary
    public KeyGenerator keyGenerator() {
        return new Cache4jKeyGenerator();
    }


    /**
     * 三个 Provider 的默认降级链，收在一处。
     *
     * <p>之前 {@code cacheStrategyReader} 与 {@code cacheManager} 各自抄了一遍同样的五行
     * {@code getIfAvailable}，改一处漏一处几乎是必然。收拢之后，"没有用户实现时用什么"
     * 只有一个答案。</p>
     *
     * <p>两个 {@code @Bean} 方法各自调用一次是<strong>有意</strong>的：
     * {@code CacheStrategyReader} 里的自举缓存与业务缓存本就该用不同实例，
     * 而这里返回的都是无状态工厂，重复解析没有副作用。</p>
     */
    private Providers resolveProviders(
            ObjectProvider<StaticLocalCache4j.Provider> staticLocalCacheProviderProvider,
            ObjectProvider<DynamicLocalCache4j.Provider> dynamicLocalCacheProviderProvider,
            ObjectProvider<CentralCache4j.Provider> centralCacheProviderProvider,
            ObjectProvider<Cache4jKeyVersionDetector> keyVersionDetectorProvider,
            ObjectProvider<Cache4jHotKeyDetector> hotKeyDetectorProvider
    ) {
        Cache4jHotKeyDetector hotKeyDetector = hotKeyDetectorProvider.getIfAvailable(UnUsableCentralHotKeyDetector4j::new);
        Cache4jKeyVersionDetector keyVersionDetector = keyVersionDetectorProvider.getIfAvailable(UnUsableCentralKeyVersionDetector4j::new);
        StaticLocalCache4j.Provider staticProvider = staticLocalCacheProviderProvider.getIfAvailable(() -> DefaultStaticLocalCache4j.provider(keyVersionDetector));
        DynamicLocalCache4j.Provider dynamicProvider = dynamicLocalCacheProviderProvider.getIfAvailable(() -> DefaultDynamicLocalCache4j.provider(keyVersionDetector, hotKeyDetector));
        CentralCache4j.Provider centralProvider = centralCacheProviderProvider.getIfAvailable(UnUsableCentralCache4j::provider);
        return new Providers(staticProvider, dynamicProvider, centralProvider);
    }

    /**
     * 三个缓存工厂的解析结果。
     *
     * @param staticProvider  静态本地缓存工厂
     * @param dynamicProvider 动态本地缓存工厂
     * @param centralProvider 中央缓存工厂
     */
    private record Providers(StaticLocalCache4j.Provider staticProvider,
                             DynamicLocalCache4j.Provider dynamicProvider,
                             CentralCache4j.Provider centralProvider) {
    }
}
