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

package com.asialjim.cache4j.config;

import com.asialjim.cache4j.Cache4jSpring;
import com.asialjim.cache4j.mapstruct.CacheStrategyConverter;
import com.asialjim.cache4j.mapper.CacheStrategyMapper;
import com.asialjim.cache4j.spring.Cache4jNamespacePackage;
import com.asialjim.cache4j.strategy.CacheStrategyDataSource;
import com.asialjim.cache4j.strategy.DatabaseCacheStrategyDataSource;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * cache4j 的装配。
 *
 * <p>{@code @Import(Cache4jSpring.class)} 带来策略读取器与缓存管理器；
 * starter 把本地换成 Caffeine、中央接 Redis；本类只补两件事：
 * "缓存声明在哪个包" 与 "Redis 的值怎么序列化"。</p>
 *
 * <p>{@code @Cache4jNamespacePackage} 告诉框架去哪个包找 {@code DemoCacheBlock}，
 * 扫出来的枚举会被翻译成策略注册进读取器。</p>
 */
@Configuration
@EnableCaching
@Import(Cache4jSpring.class)
@MapperScan("com.asialjim.cache4j.mapper")
@Cache4jNamespacePackage("com.asialjim.cache4j")
public class Cache4jDemoConfiguration {

    /**
     * 策略仓库：从数据库读。
     *
     * <p>不提供这个 bean 时，{@code Cache4jSpring} 会退到
     * {@code CacheStrategyDataSource.Default}——纯枚举翻译，改策略必须发版。</p>
     *
     * <p>换成本实现后：库里<b>有</b>该 namespace 就用库里的配置；
     * <b>没有</b>就回落到枚举声明的默认值。所以两者是叠加关系，不是替代。</p>
     *
     * @param mapper    策略表的数据访问
     * @param converter 实体与属性的映射（MapStruct 生成）
     * @return 数据源
     */
    @Bean
    @ConditionalOnMissingBean(CacheStrategyDataSource.class)
    public CacheStrategyDataSource cacheStrategyDataSource(CacheStrategyMapper mapper,
                                                           CacheStrategyConverter converter) {
        return new DatabaseCacheStrategyDataSource(mapper, converter);
    }

    /**
     * Redis 模板。
     *
     * <h2>为什么必须自定义</h2>
     * <p>Boot 自动配置给的是 {@code RedisTemplate<Object, Object>} 且用 JDK 序列化。
     * 这里需要的是 {@code RedisTemplate<String, Object>}——{@code cache4j} 的 key 布局
     * 本身就是字符串，用 JDK 序列化会在 {@code redis-cli} 里看到一堆不可读的字节，
     * 排查问题基本没法做。</p>
     *
     * <h2>序列化器的选择</h2>
     * <p>用 {@link GenericJacksonJsonRedisSerializer}：Spring Boot 4 与 Spring Data 4
     * 已经切到 Jackson 3（包名 {@code tools.jackson}），这个序列化器是配套的新实现，
     * 会写入类型信息。</p>
     *
     * <p><strong>类型信息不能省</strong>：{@code cache4j} 的负副本是一个哨兵对象，
     * 没有类型信息就还原不成原类型，{@code instanceof} 判定失败，<b>防穿透随之失效</b>。</p>
     *
     * <p>{@code java.time} 也不需要额外模块——Jackson 3 已把它并入核心。</p>
     *
     * @param factory 连接工厂（Boot 自动配置提供）
     * @return 模板
     */
    @Bean
    @ConditionalOnMissingBean(name = "redisTemplate")
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory factory) {
        // 必须开启默认类型信息：否则读回来的是 LinkedHashMap，
        // @Cacheable 的返回值转型会抛 ClassCastException。
        // 负副本的哨兵对象同样依赖类型信息才能还原。
        RedisSerializer<Object> valueSerializer = GenericJacksonJsonRedisSerializer.builder()
                .enableUnsafeDefaultTyping()
                .build();

        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(factory);
        template.setKeySerializer(StringRedisSerializer.UTF_8);
        template.setHashKeySerializer(StringRedisSerializer.UTF_8);
        template.setValueSerializer(valueSerializer);
        template.setHashValueSerializer(valueSerializer);
        template.afterPropertiesSet();
        return template;
    }
}
