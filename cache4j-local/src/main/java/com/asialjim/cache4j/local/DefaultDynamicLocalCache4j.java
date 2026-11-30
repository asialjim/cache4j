package com.asialjim.cache4j.local;

import com.asialjim.cache4j.Cache4jHotKeyDetector;
import com.asialjim.cache4j.Cache4jKey;
import com.asialjim.cache4j.Cache4jKeyVersionDetector;
import com.asialjim.cache4j.Lookup;
import com.asialjim.cache4j.level.DynamicLocalCache4j;
import com.asialjim.cache4j.strategy.CacheStrategy;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

public final class DefaultDynamicLocalCache4j<V> extends AbstractDynamicLocalCache4j<V> {
    private final CacheStrategy cacheStrategy;
    private final BoundedMap4j<String, LocalEntry<V>> boundedMap4j;

    public static DynamicLocalCache4j.Provider provider(
            Cache4jKeyVersionDetector versionDetector, Cache4jHotKeyDetector hotKeyDetector
    ) {
        return new DynamicLocalCache4j.Provider() {
            @Override
            public <V> DynamicLocalCache4j<V> provide(CacheStrategy strategy) {
                return new DefaultDynamicLocalCache4j<V>(strategy, versionDetector, hotKeyDetector);
            }
        };
    }

    /**
     * @param versionDetector 中央版本探测器
     * @param hotKeyDetector  中央热 key 探测器；{@code null} 表示 {@code coordination=LOCAL}
     */
    public DefaultDynamicLocalCache4j(CacheStrategy cacheStrategy,
                                      Cache4jKeyVersionDetector versionDetector,
                                      Cache4jHotKeyDetector hotKeyDetector) {
        super(versionDetector, hotKeyDetector);
        this.cacheStrategy = cacheStrategy;
        int capacity = Optional.ofNullable(cacheStrategy.localMaxSize()).map(Supplier::get).orElse(10_000L).intValue();
        boundedMap4j = BoundedMap4j.lru(capacity);
    }

    @Override
    protected Lookup<V> load(Cache4jKey key) {
        LocalEntry<V> local = this.boundedMap4j.get(key.key());
        if (Objects.isNull(local))
            return Lookup.miss();
        if (local.expired(System.currentTimeMillis()))
            return Lookup.miss();

        // 走父类的版本表，而不是 key 上那次构造期的取值：
        // Cache4jKey 可能被复用，它带的版本是"构造那一刻"的快照，
        // 拿它比对等于永远在看过去——对账就白做了。
        long version = local.version();
        Long currentVersion = super.version(key.key(), getCacheStrategy());
        if (Objects.equals(currentVersion, version)) {
            return local.negative() ? Lookup.negative(version) : Lookup.hit(version, local.value());
        }
        return Lookup.miss();
    }

    @Override
    protected void store(Cache4jKey key, V value) {
        long version = currentVersion(key);
        LocalEntry<V> entry = new LocalEntry<>(version, getCacheStrategy().expireAt(value), value);
        this.boundedMap4j.put(key.key(), entry);
    }

    @Override
    protected void storeNegative(Cache4jKey key) {
        long version = currentVersion(key);
        LocalEntry<V> entry = new LocalEntry<>(version, getCacheStrategy().expireAt(null), null);
        this.boundedMap4j.put(key.key(), entry);
    }

    /**
     * 当前版本：优先取 key 上带的（与中央刚同步过的那次一致），取不到再回落版本表。
     */
    private long currentVersion(Cache4jKey key) {
        Long fromKey = key.versionSupplier() == null ? null : key.versionSupplier().get();
        if (fromKey != null) {
            return fromKey;
        }
        Long fromTable = super.version(key.key(), getCacheStrategy());
        return fromTable == null ? 0L : fromTable;
    }

    @Override
    protected void clearStorage() {
        this.boundedMap4j.clear();
    }

    @Override
    protected void delete(String key, CacheStrategy strategy) {
        this.boundedMap4j.remove(key);
    }

    @Override
    public CacheStrategy getCacheStrategy() {
        return this.cacheStrategy;
    }
}
