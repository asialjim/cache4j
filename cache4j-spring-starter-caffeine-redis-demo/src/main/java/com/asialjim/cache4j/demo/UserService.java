package com.asialjim.cache4j.demo;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 演示三种缓存注解的典型用法。
 *
 * <p>{@code cacheNames} 必须与 {@link DemoCacheBlock} 里的 namespace 一致——
 * 拼错的话 {@code CacheStrategyDataSource.Default} 会用一个默认策略顶上，
 * 缓存照样"能跑"，只是策略不是你声明的那份。</p>
 */
@Service
public class UserService {

    /**
     * 记录回源次数，用来证明缓存真的挡住了调用。
     */
    private final AtomicInteger loadCount = new AtomicInteger();

    /**
     * 查用户：第一次回源，之后命中缓存。
     *
     * @param id 用户 id
     * @return 用户信息
     */
    @Cacheable(cacheNames = "demo:user", key = "#id")
    public String findUser(String id) {
        loadCount.incrementAndGet();
        simulateSlowQuery();
        return "user-" + id;
    }

    /**
     * 更新用户：写穿到中央并让本地失效。
     *
     * @param id   用户 id
     * @param name 新名字
     * @return 新值
     */
    @CachePut(cacheNames = "demo:user", key = "#id")
    public String updateUser(String id, String name) {
        return name;
    }

    /**
     * 删除用户：只给 cacheName 不给 key —— 这就是<b>清空整个 namespace</b>。
     *
     * <p>批量导入、配置变更后整块刷新都用这种写法。</p>
     */
    @CacheEvict(cacheNames = "demo:order", allEntries = true)
    public void evictAllOrders() {
        // 业务上的批量变更放这里
    }

    /**
     * @return 回源次数
     */
    public int loadCount() {
        return loadCount.get();
    }

    private void simulateSlowQuery() {
        try {
            Thread.sleep(120L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
