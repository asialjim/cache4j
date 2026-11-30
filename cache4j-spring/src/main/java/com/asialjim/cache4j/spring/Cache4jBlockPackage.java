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

import com.asialjim.cache4j.strategy.CacheBlock;
import com.asialjim.cache4j.strategy.CacheBlockTranslator;
import com.asialjim.cache4j.strategy.CacheStrategyProperty;
import com.asialjim.cache4j.strategy.CacheStrategyReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.util.ClassUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 扫描并注册：把 {@link CacheBlock} 枚举里的声明翻译成策略，注册进 {@link CacheStrategyReader}。
 *
 * <p>本类由 {@link Cache4jBlockRegister} 注册成 bean，并通过 {@code init} 在
 * <strong>bean 初始化阶段</strong>执行——这个时机很关键：此时容器里的
 * {@code CacheStrategyReader} 已经就位，而业务侧还没有任何人查过策略，
 * 不会出现"先缓存了未声明、后注册就再也拿不到"的问题。</p>
 *
 * @author Asial Jim
 */
public class Cache4jBlockPackage {

    private static final Logger log = LoggerFactory.getLogger(Cache4jBlockPackage.class);

    private static final CacheBlockTranslator TRANSLATOR = CacheBlockTranslator.INSTANCE;

    /**
     * 待扫描的包。
     */
    private final Set<String> packages;

    /**
     * 策略读取器；扫描结果通过它注册。
     */
    private final CacheStrategyReader cacheStrategyReader;

    /**
     * 容器引用；用于在注册器拿不到标记时按注解反查。
     */
    private final ListableBeanFactory beanFactory;

    public Cache4jBlockPackage(Set<String> packages,
                               CacheStrategyReader cacheStrategyReader,
                               ListableBeanFactory beanFactory) {
        this.packages = packages == null ? Set.of() : new LinkedHashSet<>(packages);
        this.cacheStrategyReader = cacheStrategyReader;
        this.beanFactory = beanFactory;
    }

    /**
     * 由 Spring 按 {@code init-method} 调用：扫描并注册。
     *
     * <p>单个声明翻译失败<strong>不中断整体注册</strong>——把能注册的注册上，
     * 失败的那条记 warn。启动期因为一条声明写错而整个应用起不来，代价太大。</p>
     */
    @SuppressWarnings("unused")
    public void init() {
        Set<String> targets = resolvePackages();
        if (targets.isEmpty()) {
            // 正常情形之一：本模块只用了 CacheManager，不扫描声明
            log.debug("[{}]-{}-{}", "缓存块声明注册", "包收集",
                    "容器内未发现 @Cache4jNamespacePackage 标记，跳过");
            return;
        }
        List<CacheStrategyProperty> decls = cacheStrategyDecls(targets);
        int registered = 0;
        for (CacheStrategyProperty property : decls) {
            try {
                cacheStrategyReader.registerIfAbsent(property);
                registered++;
            } catch (RuntimeException e) {
                log.warn("[{}]-{}-{}", "缓存块声明注册", "注册声明", "namespace=" + property.getNamespace() + " 注册失败：" + e);
            }
        }
        log.debug("[{}]-{}-{}", "缓存块声明注册", "扫描完成", "packages=" + targets + " 扫到类型=" + decls.size() + " 条声明");
    }

    /**
     * 确定要扫描的包。
     *
     * <p>优先用注册器给的：那是用户在自己类上直接 {@code @Import(Cache4jBlockRegister.class)}
     * 时读到的，最直接也最准确。</p>
     *
     * <p>给的是空集时（走 {@code @EnableCache4j} 或 {@code @Import(Cache4jSpring.class)} 的常见情形），
     * 到容器里按注解反查。这个时机能查到，是因为本方法在 <b>bean 初始化阶段</b>执行，
     * 此时用户配置类早已注册完毕；而注册器执行时容器里还没这些东西。</p>
     */
    private Set<String> resolvePackages() {
        if (!packages.isEmpty()) {
            return packages;
        }
        if (beanFactory == null) {
            return Set.of();
        }
        Set<String> found = new LinkedHashSet<>();
        for (String beanName : beanFactory.getBeanNamesForAnnotation(Cache4jNamespacePackage.class)) {
            Class<?> beanType = beanFactory.getType(beanName);
            if (beanType == null) {
                continue;
            }
            // @Configuration 默认走 CGLIB 增强，而 getType 在 bean 已实例化后返回的是增强子类，
            // 注解并不在子类上——不剥掉就会"明明找到了 bean 却读不到注解"。
            Class<?> type = ClassUtils.getUserClass(beanType);
            Cache4jNamespacePackage declared = Cache4jNamespacePackages.find(
                    type.getAnnotation(Cache4jNamespacePackage.class), 0);
            if (declared == null) {
                continue;
            }
            Cache4jNamespacePackages.add(declared, type, found);
        }
        return found;
    }

    private List<CacheStrategyProperty> cacheStrategyDecls(Set<String> targets) {
        List<CacheStrategyProperty> list = new ArrayList<>();
        List<Class<? extends CacheBlock>> scanned = CacheBlockScanner.scan(targets);
        for (Class<? extends CacheBlock> type : scanned) {
            if (!type.isEnum()) {
                // 扫描器已过滤，这里再挡一层：本体系只认枚举，普通类无法枚举出完整声明
                continue;
            }
            CacheBlock[] constants = type.getEnumConstants();
            if (constants == null) {
                continue;
            }
            for (CacheBlock block : constants) {
                if (Objects.isNull(block)) {
                    continue;
                }
                CacheStrategyProperty property = TRANSLATOR.translate(block);
                if (property != null) {
                    list.add(property);
                }
            }
        }
        return list;
    }
}
