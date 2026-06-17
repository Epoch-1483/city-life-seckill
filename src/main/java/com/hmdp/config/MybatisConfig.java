package com.hmdp.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MybatisConfig {

    //注册 MyBatis-Plus 拦截器：通过 @Bean 注解创建并注册一个 MybatisPlusInterceptor 对象
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        //向拦截器链中添加了一个 PaginationInnerInterceptor（分页内部拦截器
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }
    /*
    Spring 启动
      ↓
    扫描到 @Bean 注解
      ↓
    调用 mybatisPlusInterceptor() 方法
      ↓
    创建 MybatisPlusInterceptor 对象
      ↓
    添加分页拦截器
      ↓
    return interceptor (返回给 Spring)
      ↓
    Spring 注册到容器
      ↓
    MyBatis-Plus 获取并使用这个拦截器
      ↓
    分页功能生效

     */
}
