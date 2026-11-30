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
 * "没有中央版本来源"的占位实现：对账时一律视为<strong>版本校验不生效</strong>。
 *
 * <p>返回的每个 key 都映射到 {@code 0}，这个值有其确切含义：</p>
 * <ul>
 *   <li>{@code AbstractVersionedLocalCache4j#doReconcile} 看到 {@code containsKey} 为真，
 *       <strong>不会</strong>把本地副本当成"中央已删除"清掉；</li>
 *   <li>本地副本的版本校验里 {@code 0} 被当作"未知"，于是不参与比对。</li>
 * </ul>
 *
 * <p>换句话说：纯本地部署下没有跨节点一致性问题，版本校验本来就该整体失效，
 * 而不是把本地缓存清空。这是"没有中央缓存"的正确语义，不是"中央什么都没有"。</p>
 *
 * @author Asial Jim
 */
@Slf4j
public class UnUsableCentralKeyVersionDetector4j extends AbstractCentralKeyVersionDetector4j {

    @Override
    protected Map<String, Long> readVersions(Set<String> keys, CacheStrategy strategy) {
        log.debug("[{}]-{}-{}", "Key版本探测器", "批量获取Key版本", "未提供中央版本探测器，返回 0（不参与版本比对）");
        Map<String, Long> map = new HashMap<>(Math.max(16, keys.size() * 2));
        for (String key : keys) {
            map.put(key, 0L);
        }
        return map;
    }
}
