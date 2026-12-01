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

package com.asialjim.cache4j.local;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * <strong>有界映射</strong>：容量满后按淘汰策略挤掉最老的一条。
 *
 * <p>为什么需要它：版本表、分区索引这类"对账簿记"原本用 {@code ConcurrentHashMap}，
 * 会随着"访问过的 key 全集"无限增长——而这些簿记服务的只是"本地持有的副本"
 * （上限 {@code maxSize}），所以它们的容量也该有同样的上限。</p>
 *
 * <h2>淘汰策略</h2>
 * <ul>
 *   <li>{@link Eviction#LRU}：淘汰<strong>最久未访问</strong>的一条。适合"保留热 key 的信息"，
 *       例如版本表——热 key 的版本必须留着，冷 key 的丢了可以重建。</li>
 *   <li>{@link Eviction#FIFO}：淘汰<strong>最早写入</strong>的一条。适合"只关心有哪些条目"，
 *       例如分区索引——访问不会改变它的优先级。</li>
 * </ul>
 *
 * <h2>线程安全</h2>
 * <p>所有方法都是<strong>方法级原子</strong>（内部单锁）。因此：</p>
 * <ul>
 *   <li>不要在本类的方法外做"先读后写"的组合操作——那不在同一个临界区里；</li>
 *   <li>需要遍历时用 {@link #forEach}（持锁遍历）或 {@link #snapshot}（拷贝后遍历），
 *       <strong>不要</strong>指望 {@code snapshot} 之外拿到的东西能安全并发遍历。</li>
 * </ul>
 *
 * <p>单锁是刻意选择：簿记的访问频率低于主缓存，先保证正确与简单；
 * 若压测显示它成为瓶颈，再引入分段（与 {@code HashMapLocalCache} 同一思路）。</p>
 *
 * <p><strong>不实现 {@code Map} 接口</strong>：{@code Map} 的 {@code entrySet} / {@code keySet}
 * 会暴露可并发遍历的视图，与本类的加锁模型冲突；调用方也用不到
 * {@code merge} / {@code replaceAll} 那批默认方法。</p>
 *
 * @param <K> 键类型
 * @param <V> 值类型
 * @author Asial Jim
 */
public final class BoundedMap4j<K, V> {

    /**
     * 淘汰策略。
     */
    public enum Eviction {
        /**
         * 最久未访问先淘汰（{@code get} 也算访问）。
         */
        LRU,
        /**
         * 最早写入先淘汰（访问不影响顺序）。
         */
        FIFO
    }

    /**
     * 单次淘汰后的回调：可以据此把"已被挤出簿记"的 key 一并从别处清掉。
     *
     * @param <K> 键类型
     * @param <V> 值类型
     */
    @FunctionalInterface
    public interface EvictionListener<K, V> {
        /**
         * @param key   被淘汰的 key
         * @param value 被淘汰的值
         */
        void onEvicted(K key, V value);
    }

    private final int capacity;
    private final LinkedHashMap<K, V> map;
    private final Object lock = new Object();
    private final LongAdder evictedCount = new LongAdder();
    private volatile EvictionListener<K, V> evictionListener;

    private BoundedMap4j(int capacity, Eviction eviction) {
        this.capacity = capacity;
        this.map = new LinkedHashMap<>(Math.max(capacity, 16), 0.75f, eviction == Eviction.LRU);
    }

    /**
     * @param capacity 容量上限，必须 ≥ 1
     * @param <K>      键类型
     * @param <V>      值类型
     * @return LRU 有界映射
     */
    public static <K, V> BoundedMap4j<K, V> lru(int capacity) {
        return new BoundedMap4j<>(requirePositive(capacity), Eviction.LRU);
    }

    /**
     * @param capacity 容量上限，必须 ≥ 1
     * @param <K>      键类型
     * @param <V>      值类型
     * @return FIFO 有界映射
     */
    public static <K, V> BoundedMap4j<K, V> fifo(int capacity) {
        return new BoundedMap4j<>(requirePositive(capacity), Eviction.FIFO);
    }

    /**
     * 注册淘汰回调；重复注册以最后一次为准。
     *
     * @param listener 回调；{@code null} 表示取消
     */
    @SuppressWarnings("UnusedReturnValue")
    public BoundedMap4j<K,V> onEvicted(EvictionListener<K, V> listener) {
        this.evictionListener = listener;
        return this;
    }

    /**
     * 读一条，<strong>并刷新它的淘汰顺序</strong>。
     *
     * <p>{@code accessOrder=true}（LRU）时，这次 {@code get} 会把该 key 移到队尾，
     * 于是"读一下"就等于"访问一次"，让它免于被淘汰。这正是缓存想要的语义。</p>
     *
     * <p>要纯观测而不影响淘汰顺序时不能用本方法——目前本类没有提供 {@code peek}，
     * 需要的话用 {@link #snapshot()} 拿一份拷贝再查。</p>
     *
     * @param key 键
     * @return 值；不存在返回 {@code null}
     */
    public V get(K key) {
        synchronized (lock) {
            return map.get(key);        // accessOrder=true 时这一步会刷新 LRU 顺序
        }
    }

    /**
     * 写入一条；容量满时淘汰最老的一条。
     *
     * @param key   键
     * @param value 值
     * @return 该 key 原有的值；不存在返回 {@code null}
     */
    public V put(K key, V value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        V previous;
        List<Map.Entry<K, V>> evicted;
        synchronized (lock) {
            previous = map.put(key, value);
            evicted = trim();
        }
        fireEvicted(evicted);
        return previous;
    }

    /**
     * 批量写入：<strong>整批共用一个临界区</strong>，且每条写入后立即按需淘汰，
     * 所以中途容量也不会被瞬时打穿。
     *
     * <p>淘汰回调在锁外逐条触发——回调里可以安全地回调本类或做别的事。</p>
     *
     * @param entries 待写入的键值对
     */
    public void putAll(Map<? extends K, ? extends V> entries) {
        Objects.requireNonNull(entries, "entries");
        if (entries.isEmpty()) {
            return;
        }
        List<Map.Entry<K, V>> evicted = new ArrayList<>(Math.min(entries.size(), 16));
        synchronized (lock) {
            entries.forEach((key, value) -> {
                map.put(Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
                evicted.addAll(trim());
            });
        }
        fireEvicted(evicted);
    }

    /**
     * 仅当 key 不存在时写入。
     *
     * @param key   键
     * @param value 值
     * @return 该 key 原有的值；本次写入成功返回 {@code null}
     */
    public V putIfAbsent(K key, V value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        V existing;
        List<Map.Entry<K, V>> evicted = List.of();
        synchronized (lock) {
            existing = map.putIfAbsent(key, value);
            if (existing == null) {
                evicted = trim();
            }
        }
        fireEvicted(evicted);
        return existing;
    }

    /**
     * 不存在则用 {@code mappingFunction} 算一个并写入。
     *
     * <p>{@code mappingFunction} 在锁内执行：它应该只做纯计算，不要回调本类，
     * 也不要长时间阻塞。</p>
     *
     * @param key             键
     * @param mappingFunction 值生成函数
     * @return 现存值或新算出的值
     */
    public V computeIfAbsent(K key, Function<? super K, ? extends V> mappingFunction) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(mappingFunction, "mappingFunction");
        List<Map.Entry<K, V>> evicted = List.of();
        V result;
        synchronized (lock) {
            V current = map.get(key);
            if (current != null) {
                return current;
            }
            result = Objects.requireNonNull(mappingFunction.apply(key), "mappingFunction 返回 null");
            map.put(key, result);
            evicted = trim();
        }
        fireEvicted(evicted);
        return result;
    }

    /**
     * 删除一条，<strong>不</strong>刷新其它条目的淘汰顺序。
     *
     * <p>返回值是该 key 原有的值，便于调用方判断"到底删掉了什么"——
     * 对负副本来说这个返回值是 {@code null}，与"本来就不存在"无法区分，
     * 但那不影响删除本身的结果。</p>
     *
     * @param key 键
     * @return 该 key 原有的值；不存在返回 {@code null}
     */
    public V remove(K key) {
        synchronized (lock) {
            return map.remove(key);
        }
    }

    /**
     * 判断是否存在，<strong>不</strong>刷新淘汰顺序。
     *
     * <p>这点与 {@link #get} 不同：{@code get} 在 LRU 下会移动条目，
     * 而这里走的是 {@code Map#containsKey}，不触碰顺序。所以"探活"式的查询
     * 不会让被查的 key 免于淘汰，这是刻意的。</p>
     *
     * @param key 键
     * @return 是否存在
     */
    public boolean containsKey(K key) {
        synchronized (lock) {
            return map.containsKey(key);
        }
    }

    /**
     * 当前条目数（<b>精确值</b>）。
     *
     * <p>本类所有操作都走同一把 {@code lock}，所以这里读到的一定是某一时刻的完整状态，
     * 不会出现"并发下略滞后"的估算偏差。代价是所有读写串行——对本地缓存这种
     * 单次操作都在微秒级的场景可以接受，也省掉了一堆无锁结构的一致性推理。</p>
     *
     * @return 条目数
     */
    public int size() {
        synchronized (lock) {
            return map.size();
        }
    }

    /**
     * 是否为空。
     *
     * @return {@code true} 表示当前没有任何条目
     */
    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * 容量上限。
     *
     * <p>是构造时定下的硬上限，不是"当前还能放多少"。达到上限后按淘汰策略挤掉旧条目，
     * 而不是拒绝写入——缓存永远不该因为满了就让调用方失败。</p>
     *
     * @return 容量上限
     */
    public int capacity() {
        return capacity;
    }

    /**
     * 累计被淘汰的条目数（自构造以来）。
     *
     * <p>这是判断"容量配得够不够"的第一手依据：持续增长说明一直在挤掉旧条目，
     * 缓存命中率被容量卡住了，该放大 {@code localMaxSize} 或者换策略。</p>
     *
     * @return 累计淘汰数
     */
    public long evictedCount() {
        return evictedCount.sum();
    }

    /**
     * 清空全部条目。
     *
     * <p>不清淘汰计数——那是历史统计，清空数据不等于"从来没淘汰过"。</p>
     */
    public void clear() {
        synchronized (lock) {
            map.clear();
        }
    }

    /**
     * 持锁遍历——遍历期间其它线程的写入会等待，因此可以安全地边遍历边处理。
     *
     * @param action 处理函数
     */
    public void forEach(BiConsumer<? super K, ? super V> action) {
        Objects.requireNonNull(action, "action");
        synchronized (lock) {
            map.forEach(action);
        }
    }

    /**
     * 拷贝一份当前内容，返回的 Map 与内部状态再无关联，可随意遍历。
     *
     * @return 快照（保序）
     */
    public Map<K, V> snapshot() {
        synchronized (lock) {
            return new LinkedHashMap<>(map);
        }
    }

    @Override
    public String toString() {
        return "BoundedMap4j{capacity=" + capacity + ", size=" + size()
                + ", evicted=" + evictedCount() + '}';
    }

    /**
     * 淘汰超出容量的部分。
     *
     * <p><strong>容量未超时不淘汰任何条目</strong>（返回空列表，零分配）——
     * 只有"加入新元素后总数大于构造时给的容量"才会挤掉最老的。</p>
     *
     * <p>用 {@code while} 而不是 {@code if}：常规路径每次只加一条，最多超 1；
     * 但一旦出现"一次加多条"的调用，{@code if} 会残留超标，{@code while} 能兜住。</p>
     *
     * @return 被淘汰的条目（按淘汰顺序）；未淘汰返回空列表
     */
    private List<Map.Entry<K, V>> trim() {
        if (map.size() <= capacity) {
            return List.of();
        }
        List<Map.Entry<K, V>> evicted = new ArrayList<>(2);
        while (map.size() > capacity) {
            Iterator<Map.Entry<K, V>> it = map.entrySet().iterator();
            Map.Entry<K, V> eldest = it.next();
            it.remove();
            evictedCount.increment();
            evicted.add(eldest);
        }
        return evicted;
    }

    private void fireEvicted(List<Map.Entry<K, V>> evicted) {
        if (evicted.isEmpty()) {
            return;
        }
        EvictionListener<K, V> listener = this.evictionListener;
        if (listener == null) {
            return;
        }
        for (Map.Entry<K, V> entry : evicted) {
            listener.onEvicted(entry.getKey(), entry.getValue());
        }
    }

    private static int requirePositive(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity 必须 >= 1：" + capacity);
        }
        return capacity;
    }
}
