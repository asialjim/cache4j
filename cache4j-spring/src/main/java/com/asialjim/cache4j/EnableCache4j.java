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

package com.asialjim.cache4j;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@ComponentScan
@Target(ElementType.TYPE)
@Import(Cache4jSpring.class)
@Retention(RetentionPolicy.RUNTIME)
/**
 * 开启 cache4j 的注解式入口。
 *
 * <p>等价于同时写上 {@code @Import(Cache4jSpring.class)} 与 {@code @ComponentScan}。
 * 用它比自己拼导入更省事，也避免漏掉扫描。</p>
 *
 * <pre>{@code
 * @EnableCache4j
 * @Cache4jNamespacePackage("com.example.cache")
 * @Configuration
 * class CacheConfig { }
 * }</pre>
 *
 * <p>注意 {@code @Cache4jNamespacePackage} 要标在<b>用户自己的配置类</b>上——
 * 框架会在容器就绪后按注解反查，不依赖注解与 {@code @Import} 写在同一个类里。</p>
 */
public @interface EnableCache4j {
}
