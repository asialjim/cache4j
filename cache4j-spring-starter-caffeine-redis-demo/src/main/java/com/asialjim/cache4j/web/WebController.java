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

package com.asialjim.cache4j.web;

import com.asialjim.cache4j.strategy.CacheStrategy;
import com.asialjim.cache4j.strategy.CacheStrategyReader;
import com.asialjim.cache4j.po.StaticEntry;
import com.asialjim.cache4j.service.DemoService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 演示接口：用同样的调用方式观察三种本地策略的差异。
 *
 * <p>每个查询接口都会返回本次请求的耗时与累计数据库查询次数——
 * 多调几次就能直观看出"本地命中 / 中央命中 / 回源"的区别。</p>
 */
@RestController
@RequestMapping("/demo")
public class WebController {

    private final DemoService service;
    private final CacheStrategyReader strategyReader;

    public WebController(DemoService service, CacheStrategyReader strategyReader) {
        this.service = service;
        this.strategyReader = strategyReader;
    }

    /**
     * 看某个 namespace 当前生效的策略。
     *
     * <p>排查"我明明改了配置怎么没效果"时，第一步就该看这个——
     * 它会如实告诉你代码里此刻用的是哪份策略。</p>
     *
     * <p>时长字段一律以<b>秒</b>呈现：{@code CacheStrategyProperty} 就是这么定义的，
     * 这里不做单位转换，避免"库里写 60，返回却像 60000"这种对不上的情况。</p>
     *
     * @param namespace 命名空间
     * @return 生效中的策略关键字段
     */
    @GetMapping("/strategy/{namespace}")
    public Map<String, Object> strategy(@PathVariable String namespace) {
        CacheStrategy strategy = strategyReader.namespaceOf(namespace);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("namespace", strategy.namespace());
        result.put("localStrategy", String.valueOf(strategy.localStrategy().get()));
        result.put("localMaxSize", String.valueOf(strategy.localMaxSize().get()));
        result.put("localTtlSeconds", String.valueOf(strategy.localTtl().get()));
        result.put("centralTtlSeconds", String.valueOf(strategy.centralTtl().get()));
        result.put("hotThresholdQps", String.valueOf(strategy.hotThresholdQps().get()));
        result.put("coolQps", String.valueOf(strategy.coolQps().get()));
        result.put("hotWindowSeconds", String.valueOf(strategy.hotWindow().get()));
        return result;
    }

    /**
     * STATIC：本地全量缓存。
     *
     * @param id 主键
     * @return 实体 + 观测信息
     */
    @GetMapping("/static/{id}")
    public Map<String, Object> staticById(@PathVariable Long id) {
        return timed("static", () -> service.staticById(id));
    }

    /**
     * DYNAMIC：只有热点进本地。多调几次同一个 key，观察何时开始变快。
     *
     * @param id 主键
     * @return 实体 + 观测信息
     */
    @GetMapping("/dynamic/{id}")
    public Map<String, Object> dynamicById(@PathVariable Long id) {
        return timed("dynamic", () -> service.dynamicById(id));
    }

    /**
     * NONE：本地不缓存。
     *
     * @param id 主键
     * @return 实体 + 观测信息
     */
    @GetMapping("/none/{id}")
    public Map<String, Object> noneById(@PathVariable Long id) {
        return timed("none", () -> service.noneById(id));
    }

    /**
     * 写穿：更新后立即返回新值。
     *
     * @param id      主键
     * @param name    新名字
     * @param payload 新内容
     * @return 更新后的实体
     */
    @PutMapping("/static/{id}")
    public StaticEntry update(@PathVariable Long id,
                              @RequestParam String name,
                              @RequestParam(required = false) String payload) {
        return service.updateStatic(id, name, payload);
    }

    /**
     * 单条失效。
     *
     * @param id 主键
     * @return 操作结果
     */
    @DeleteMapping("/dynamic/{id}")
    public Map<String, Object> evictDynamic(@PathVariable Long id) {
        service.evictDynamic(id);
        return Map.of("evicted", id);
    }

    /**
     * 清空整个 namespace。
     *
     * <p>等价于 {@code DELETE FROM table}（不带 WHERE）——影响面是整个 namespace，不可撤回。</p>
     *
     * @return 操作结果
     */
    @DeleteMapping("/static/all")
    public Map<String, Object> evictAllStatic() {
        service.evictAllStatic();
        return Map.of("evicted", "demo:static");
    }

    /**
     * 造演示数据。
     *
     * @param size 数量
     * @return 生成条数
     */
    @PostMapping("/seed")
    public Map<String, Object> seed(@RequestParam(defaultValue = "10") int size) {
        return Map.of("seeded", service.seed(size));
    }

    /**
     * 重置查询计数，便于分段观察。
     *
     * @return 操作结果
     */
    @PostMapping("/reset")
    public Map<String, Object> reset() {
        service.resetQueryCount();
        return Map.of("reset", true);
    }

    /**
     * 包一层观测：耗时 + 累计查询次数。
     */
    /**
     * 包一层观测：本次耗时 + 累计回源次数。
     *
     * <p>耗时用 {@code System.nanoTime()} 而不是 {@code currentTimeMillis}——
     * 后者精度只到毫秒且受系统时钟调整影响，而这里要区分的是"本地命中(微秒级)"
     * 与"回源(毫秒级)"的量级差。</p>
     *
     * <p>回源次数是<b>累计</b>值，分段观察前要先调 {@code POST /demo/reset} 清零。</p>
     *
     * @param strategy 策略名，仅用于回显
     * @param action   实际调用
     * @return 观测结果
     */
    private Map<String, Object> timed(String strategy, java.util.function.Supplier<Object> action) {
        long start = System.nanoTime();
        Object value = action.get();
        long costMicros = (System.nanoTime() - start) / 1_000L;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("strategy", strategy);
        result.put("costMicros", costMicros);
        result.put("dbQueryCount", service.queryCount());
        result.put("value", value);
        return result;
    }
}
