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

import com.asialjim.cache4j.strategy.CacheStrategyReader;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.type.AnnotationMetadata;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 把 {@link Cache4jNamespacePackage} 声明的包扫一遍，找到实现 {@code CacheBlock} 的枚举，
 * 在容器启动时自动注册进 {@link CacheStrategyReader}。
 *
 * <p>执行链路：本类只负责"收集包名 + 注册一个延迟执行的 bean 定义"；
 * 真正的扫描与注册发生在 {@link Cache4jBlockPackage#init()}，那是 bean 初始化阶段，
 * 此时容器里的 {@code CacheStrategyReader} 已经就位。</p>
 *
 * <h2>为什么构造器参数是 {@link BeanFactory} 而不是 {@code ApplicationContext}</h2>
 * <p>{@link ImportBeanDefinitionRegistrar} 由 Spring 内部实例化，构造器参数受
 * {@code BeanUtils.getResolvableConstructor} 约束，只接受 {@code Environment}、
 * {@code BeanFactory}、{@code ResourceLoader}、{@code ClassLoader} 或全部无参。
 * 换成 {@code ApplicationContext} 会让本类无法被构造，容器启动即失败。</p>
 *
 * <p>{@code BeanFactory} 接口本身没有"按类型查 bean 名"的方法，需要转成
 * {@link ListableBeanFactory}——Spring 注入的实际类型就是它。</p>
 *
 * @author Asial Jim
 */
@RequiredArgsConstructor
public class Cache4jBlockRegister implements ImportBeanDefinitionRegistrar {

    private static final Logger log = LoggerFactory.getLogger(Cache4jBlockRegister.class);

    private final BeanFactory beanFactory;

    @Override
    public void registerBeanDefinitions(
            @SuppressWarnings("NullableProblems") AnnotationMetadata metadata,
            @SuppressWarnings("NullableProblems") BeanDefinitionRegistry registry
    ) {
        //noinspection ConstantValue
        if (Objects.isNull(metadata) || Objects.isNull(registry))
            return;

        // 这里读到的 metadata 是「导入本注册器的那个类」。走 @EnableCache4j 或
        // @Import(Cache4jSpring.class) 时，那个类是框架自己的 Cache4jSpring，
        // 上面不可能有业务的 @Cache4jNamespacePackage —— 所以这里经常是空集。
        // 空集不能当成"没声明"：真正的收集推迟到 Cache4jBlockPackage.init()，
        // 那时容器已完整，可以按注解反查。
        Set<String> packages = new HashSet<>();
        Cache4jNamespacePackages.collect(resolveClass(metadata.getClassName()), packages);

        // 只查 bean 定义，不触发实例化（第三个参数 allowEagerInit=false）
        ListableBeanFactory listable = (ListableBeanFactory) beanFactory;
        String[] names = listable.getBeanNamesForType(CacheStrategyReader.class, true, false);
        //noinspection ConstantValue
        if (Objects.isNull(names) || names.length == 0) {
            log.warn("[{}]-{}-{}", "缓存块声明注册", "包收集",
                    "Spring容器内不存在 CacheStrategyReader 实例，无法注册；声明包=" + packages);
            return;
        }

        BeanDefinitionBuilder builder = BeanDefinitionBuilder.genericBeanDefinition(Cache4jBlockPackage.class);
        builder.addConstructorArgValue(packages);
        builder.addConstructorArgReference(names[0]);
        builder.addConstructorArgValue(beanFactory);
        builder.setInitMethodName("init");
        AbstractBeanDefinition beanDefinition = builder.getBeanDefinition();
        String beanName = "inner" + metadata.getClassName() + "Cache4jBlocks";
        registry.registerBeanDefinition(beanName, beanDefinition);
    }

    // ------------------------------------------------------------------ 包收集

    /**
     * 按类名取 Class。
     *
     * @param name 类名
     * @return 对应的 Class；加载失败返回 {@code null}
     */
    private Class<?> resolveClass(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException | LinkageError e) {
            log.warn("[{}]-{}-{}", "缓存块声明注册", "包收集", "找不到类:" + name + "，原因=" + e);
            return null;
        }
    }
}
