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

package com.asialjim.cache4j.spring;

import com.asialjim.cache4j.Cache4jHotKeyDetector;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.central.redis.RedisClient4j;
import com.asialjim.cache4j.level.CentralCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.RedisTemplate;

/**
 * Redis 版中央缓存的装配。
 *
 * <h2>怎么起作用</h2>
 * <p>{@code cache4j-spring} 的 {@code Cache4jSpring} 里，所有零件都是这样取的：</p>
 * <pre>{@code
 * centralCacheProviderProvider.getIfAvailable(UnUsableCentralCache4j::provider);
 * }</pre>
 * <p>本类一旦把 {@link CentralCache4j.Provider} 之类的 bean 放进容器，
 * 那几处 {@code getIfAvailable} 就会取到 Redis 版，默认的 {@code UnUsable*} 自动让位。
 * <strong>装配链一行都不用改</strong>——这是那套"单层 {@code @Bean} + {@code ObjectProvider}"
 * 设计的回报。</p>
 *
 * <h2>依赖前提</h2>
 * <p>需要容器里存在一个 {@code RedisTemplate<String, V>}，且已配置
 * {@code RedisConnectionFactory} 与 {@code valueSerializer}。
 * 本类不创建 {@code RedisTemplate}——连接怎么建、值怎么序列化，是使用方的决定。</p>
 *
 * <h2>要覆盖这里的默认</h2>
 * <p>定义自己的同类型 {@code @Bean} 并加 {@code @Primary} 即可；也可以干脆不引入本配置类。</p>
 *
 * @author Asial Jim
 */
@Slf4j
@Configuration
public class Cache4jSpringRedisConfiguration {

    /**
     * Redis 客户端：本模块的核心实现。
     *
     * @param redisTemplate 使用方提供的模板；值序列化器由它决定
     * @return 客户端
     */
    @Bean
    public RedisClient4j<Object> redisClient4j(RedisTemplate<String, Object> redisTemplate) {
        RedisTemplateRedisClient4j<Object> client = new RedisTemplateRedisClient4j<>(redisTemplate);
        log.debug("[{}]-{}-{}", "SpringRedis", "装配", "RedisClient4j 已就绪");
        return client;
    }

    /**
     * 中央缓存的工厂：每个 namespace 一个实例，绑定各自的策略。
     */
    @Bean
    public CentralCache4j.Provider centralCacheProvider(RedisClient4j<Object> redisClient4j) {
        // Provider#provide 是泛型方法，lambda 无法推断；用匿名类显式声明
        return new CentralCache4j.Provider() {
            @Override
            @SuppressWarnings("unchecked")
            public <V> CentralCache4j<V> provide(CacheStrategy strategy) {
                return new SpringRedisCentralCache4j<>((RedisClient4j<V>) redisClient4j, strategy);
            }
        };
    }

    /**
     * 版本探测器：对账时一次 {@code HMGET} 取回一批 key 的版本。
     */
    @Bean
    public Cache4jKeyVersionDetector cache4jKeyVersionDetector(RedisClient4j<Object> redisClient4j) {
        return new SpringRedisKeyVersionDetector4j(redisClient4j);
    }

    /**
     * 热度探测器：上报与读回都在服务端完成。
     */
    @Bean
    public Cache4jHotKeyDetector cache4jHotKeyDetector(RedisClient4j<Object> redisClient4j) {
        return new SpringRedisHotKeyDetector4j(redisClient4j);
    }
}
