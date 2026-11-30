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

package com.asialjim.cache4j.central;

import com.asialjim.cache4j.strategy.CacheStrategy;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * "没有中央热度来源"的占位实现：热度全部记作 0，上报全部忽略。
 *
 * <p>配合 {@code coordination=LOCAL} 使用：本地自己判热点、自己降温，
 * 不向任何地方汇报。这是单机部署下的正常形态。</p>
 *
 * <p>日志走 {@code debug}：热度上报是周期性的（默认每 20 秒一次），
 * 每次都 {@code warn} 会让日志被同一句话填满，而信息量只有一句。</p>
 *
 * @author Asial Jim
 */
@Slf4j
public class UnUsableCentralHotKeyDetector4j extends AbstractCentralHotKeyDetector4j {

    @Override
    protected void accumulate(Map<String, Long> batch, CacheStrategy strategy) {
        log.debug("[{}]-{}-{}", "Key热度探测器", "上报key热度", "未提供中央热度探测器，忽略");
    }

    @Override
    protected Map<String, Long> readCounts(Set<String> keys, CacheStrategy strategy) {
        log.debug("[{}]-{}-{}", "Key热度探测器", "批量获取Key热度", "未提供中央热度探测器，返回 0");
        Map<String, Long> map = new HashMap<>(Math.max(16, keys.size() * 2));
        for (String key : keys) {
            map.put(key, 0L);
        }
        return map;
    }
}
