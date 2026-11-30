package com.asialjim.cache4j.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 清理策略自举缓存的历史残留。
 *
 * <h2>这是个 workaround，不是设计的一部分</h2>
 * <p>{@code _stg_} 是 cache4j 用来缓存「策略对象」的自举 namespace。它缓存的是
 * {@code CacheStrategy}——一个字段全是 {@code Supplier} 的 record。</p>
 *
 * <p>问题在于 {@code _stg_} 和其它 namespace 一样会写中央。而 {@code Supplier} 字段
 * 序列化出来是 lambda 的隐藏类名（形如
 * {@code CacheStrategyProperty$$Lambda/0x00007a3ce0646d08}），<b>其中的哈希每次 JVM
 * 启动都不同</b>。于是：</p>
 *
 * <ol>
 *   <li>本进程写进去，本进程读得回来——所以第一次跑一切正常；</li>
 *   <li>重启之后，Redis 里留着上一轮的类名，反序列化抛
 *       {@code SerializationException: Could not resolve type id ...}；</li>
 *   <li>该异常触发 failOpen，策略缓存整体失效，<b>每次请求都回源</b>——缓存等于不存在。</li>
 * </ol>
 *
 * <h2>正确的修法在哪</h2>
 * <p>在 {@code cache4j-central}：{@code _stg_} 存的是本节点自己算出来的策略对象，
 * 既没有跨节点共享的语义，也无法被跨进程还原，<b>本就不该写中央</b>。
 * 这不是 demo 能改的，所以这里先在启动时把历史残留清掉，保证 demo 能正常演示。</p>
 *
 * <p>待 {@code _stg_} 不再写中央之后，本类应直接删除。</p>
 */
@Slf4j
@Component
public class SelfCacheCleaner implements ApplicationRunner {

    private static final String SELF_CACHE_PATTERN = "*_stg_*";

    private final RedisTemplate<String, Object> redisTemplate;

    public SelfCacheCleaner(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        Set<String> stale = redisTemplate.keys(SELF_CACHE_PATTERN);
        if (stale == null || stale.isEmpty()) {
            return;
        }
        redisTemplate.delete(stale);
        log.warn("[{}-{}]-{}-{}", "策略自举缓存", "清理", "删除历史残留", stale.size());
    }
}
