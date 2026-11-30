package com.asialjim.cache4j.demo;

import com.asialjim.cache4j.Cache4jSpring;
import com.asialjim.cache4j.KeyEncoder;
import com.asialjim.cache4j.key.StringKeyEncoder;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.jsontype.impl.LaissezFaireSubTypeValidator;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * demo 的装配：连接、序列化、缓存管理器。
 *
 * <p>三个模块各管一段，本类只补最后一段：</p>
 * <ul>
 *   <li>{@code @Import(Cache4jSpring.class)} —— 策略读取器 + 整条默认降级链；</li>
 *   <li>{@code cache4j-spring-starter-caffeine-redis} —— 本地换成 Caffeine、中央接 Redis；</li>
 *   <li><strong>本类</strong> —— 连到哪个 Redis、值怎么序列化。</li>
 * </ul>
 *
 * <p>有 Spring Boot 时这些不用写：starter 自带的 {@code spring.factories}
 * 会自动加载配置类，{@code RedisTemplate} 由 Boot 的 autoconfigure 提供。
 * 这里显式声明，是为了在没有 Boot 的环境里也能直接跑。</p>
 */
@Configuration
@EnableCaching
@Import(Cache4jSpring.class)
public class DemoConfiguration {

    /**
     * Redis 连接。
     *
     * @return 连接工厂
     */
    @Bean
    public LettuceConnectionFactory redisConnectionFactory() {
        return new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 6379));
    }

    /**
     * 值的序列化。
     *
     * <p>key 用字符串：key 布局本身就是字符串，用 JDK 序列化会在
     * {@code redis-cli} 里看到一堆不可读的字节。</p>
     *
     * <p>值开启默认类型信息，否则读回来是 {@code LinkedHashMap}；
     * 负副本的哨兵尤其依赖它——没有类型信息就还原不成原类型。</p>
     *
     * @param factory 连接工厂
     * @return 模板
     */
    @Bean
    public RedisTemplate<String, Object> redisTemplate(LettuceConnectionFactory factory) {
        ObjectMapper mapper = new ObjectMapper();
        mapper.activateDefaultTyping(LaissezFaireSubTypeValidator.instance,
                ObjectMapper.DefaultTyping.NON_FINAL, JsonTypeInfo.As.PROPERTY);

        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(factory);
        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(new GenericJackson2JsonRedisSerializer(mapper));
        template.setHashValueSerializer(new StringRedisSerializer());
        template.afterPropertiesSet();
        return template;
    }

    /**
     * key 编码器。
     *
     * <p>{@code Cache4jSpring} 的 {@code cacheManager} 对它做了兜底（没有就用
     * {@code StringKeyEncoder}），所以业务项目里这一步通常可以省掉。
     * 这里显式声明是为了演示"想自定义 key 编码时怎么接"。</p>
     *
     * @return 编码器
     */
    @Bean
    public KeyEncoder keyEncoder() {
        return StringKeyEncoder.INSTANCE;
    }
}
