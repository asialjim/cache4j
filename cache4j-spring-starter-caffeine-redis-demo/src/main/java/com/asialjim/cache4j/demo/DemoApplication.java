package com.asialjim.cache4j.demo;

import com.asialjim.cache4j.Cache4jSpring;
import com.asialjim.cache4j.spring.Cache4jNamespacePackage;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 演示入口：启动容器，跑一遍缓存读写，打印观察到的行为。
 *
 * <p>不用 Spring Boot（本机仓库里没有与 BOM 匹配的 Boot 版本），
 * 直接用 {@code AnnotationConfigApplicationContext}。
 * 有 Boot 时只需一个 {@code @SpringBootApplication}，其余由 starter 的
 * {@code spring.factories} 自动装配。</p>
 */
public class DemoApplication {

    /**
     * demo 自己的配置。
     *
     * <p>{@code @Cache4jNamespacePackage} 告诉框架"我的缓存声明在哪个包"，
     * {@link Cache4jSpring} 会把它扫出来注册进策略读取器。</p>
     */
    @Configuration
    @ComponentScan
    @Cache4jNamespacePackage("com.asialjim.cache4j.demo")
    public static class DemoBootstrap {
    }

    public static void main(String[] args) {
        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(DemoBootstrap.class)) {

            UserService service = context.getBean(UserService.class);

            System.out.println("=== 1. 首次查询：应该回源 ===");
            long start = System.currentTimeMillis();
            System.out.println("结果：" + service.findUser("1001"));
            System.out.println("耗时：" + (System.currentTimeMillis() - start) + " ms");
            System.out.println("回源次数：" + service.loadCount());

            System.out.println();
            System.out.println("=== 2. 再次查询：DYNAMIC 策略下冷 key 不进本地，应仍走中央 ===");
            start = System.currentTimeMillis();
            System.out.println("结果：" + service.findUser("1001"));
            System.out.println("耗时：" + (System.currentTimeMillis() - start) + " ms");
            System.out.println("回源次数：" + service.loadCount() + "（未增加说明缓存生效）");

            System.out.println();
            System.out.println("=== 3. 模拟热点：连续读同一个 key 直到升热 ===");
            for (int i = 0; i < 6000; i++) {
                service.findUser("1001");
            }
            System.out.println("回源次数：" + service.loadCount());

            System.out.println();
            System.out.println("=== 4. 更新：写穿到中央并让本地失效 ===");
            System.out.println("更新后：" + service.updateUser("1001", "renamed"));
            System.out.println("查询结果：" + service.findUser("1001"));

            System.out.println();
            System.out.println("=== 5. 清空整个 namespace ===");
            service.evictAllOrders();
            System.out.println("demo:order 已清空");

            System.out.println();
            System.out.println("demo 执行完毕");
        }
    }
}
