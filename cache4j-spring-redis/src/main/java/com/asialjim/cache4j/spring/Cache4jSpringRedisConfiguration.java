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
     * 把 Spring 的 {@link RedisTemplate} 适配成 cache4j 的 Redis 客户端。
     *
     * <p>适配层只做两件事：把 key 与载荷转成字节、把 Lua 的返回码翻成 Java 类型。
     * key 布局、版本表、TTL 计算全在上层，换一个存储（Memcached、数据库）
     * 只需另写一个本接口的实现，上层不用动。</p>
     *
     * <p><b>对 {@code RedisTemplate} 的要求</b>：值序列化器必须写入类型信息。
     * 否则读回来是 {@code LinkedHashMap}，负副本的哨兵也还原不成原类型，
     * 防穿透随之静默失效。默认的 JDK 序列化虽然也能用，但 key 在 {@code redis-cli}
     * 里不可读，排查问题时基本没法看。</p>
     *
     * @param redisTemplate 已配置好的模板，key 用字符串、值用带类型信息的 JSON
     * @return cache4j 的 Redis 客户端
     */
    @Bean
    public RedisClient4j<Object> redisClient4j(RedisTemplate<String, Object> redisTemplate) {
        RedisTemplateRedisClient4j<Object> client = new RedisTemplateRedisClient4j<>(redisTemplate);
        log.debug("[{}]-{}-{}", "SpringRedis", "装配", "RedisClient4j 已就绪");
        return client;
    }

    /**
     * 中央缓存的工厂：按 namespace 的策略现建一个 Redis 实现。
     *
     * <p>工厂而不是单例，是因为每个 namespace 的策略不同（TTL、抖动比例都不一样），
     * 中央缓存实例必须绑定自己那份策略。</p>
     *
     * @param redisClient4j Redis 客户端
     * @return 中央缓存工厂
     */
    @Bean
    public CentralCache4j.Provider centralCacheProvider(RedisClient4j<Object> redisClient4j) {
        // Provider#provide 是泛型方法，lambda 无法推断；用匿名类显式声明
        return new CentralCache4j.Provider() {
            @Override
            public <V> CentralCache4j<V> provide(CacheStrategy strategy) {
                //noinspection unchecked
                return new SpringRedisCentralCache4j<>((RedisClient4j<V>) redisClient4j, strategy);
            }
        };
    }

    /**
     * 版本探测器：对账时批量读中央版本。
     *
     * <p>它读的是每 namespace 的 {@code __rev} HASH，拿不到会返回 0，
     * 上层据此判定"版本不一致"并回源——宁可多回源，也不把旧副本当成新的。</p>
     *
     * @param redisClient4j Redis 客户端
     * @return 版本探测器
     */
    @Bean
    public Cache4jKeyVersionDetector cache4jKeyVersionDetector(RedisClient4j<Object> redisClient4j) {
        return new SpringRedisKeyVersionDetector4j(redisClient4j);
    }

    /**
     * 热度探测器：DYNAMIC 策略下用来校准本地草图。
     *
     * <p>本地草图只看得到本节点的流量，多节点部署时必须通过它汇总成全局热度，
     * 否则每个节点都以为自己看到的那点访问量就是全部，热点永远升不起来。</p>
     *
     * @param redisClient4j Redis 客户端
     * @return 热度探测器
     */
    @Bean
    public Cache4jHotKeyDetector cache4jHotKeyDetector(RedisClient4j<Object> redisClient4j) {
        return new SpringRedisHotKeyDetector4j(redisClient4j);
    }
}
