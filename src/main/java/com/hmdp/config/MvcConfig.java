package com.hmdp.config;

import com.hmdp.utils.LoginInterceptor;
import com.hmdp.utils.RefreshTokenInterceptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.annotation.Resource;

/**
 * 拦截器配置类
 */
@Configuration //告诉 Spring "这是一个配置类"，类似于 XML 配置文件的作用
public class MvcConfig implements WebMvcConfigurer { //实现 Spring MVC 的配置接口，允许我们自定义 MVC 的行为（比如添加拦截器、配置静态资源等）

    //注入Redis模版
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 重写拦截器配置方法,用来添加拦截器，拦截指定路径
     * @param interceptorRegistry
     */
    @Override
    public void addInterceptors(InterceptorRegistry interceptorRegistry) { //InterceptorRegistry: 拦截器注册器，用来添加和管理拦截器

        //配置 Token 刷新拦截器（先执行）
        interceptorRegistry
                .addInterceptor(new RefreshTokenInterceptor(stringRedisTemplate))
                .addPathPatterns("/**").order(0); //拦截所有路径

        //拦截需要登录才能访问的接口（比如下单、收藏、评论等）
        interceptorRegistry
                .addInterceptor(new LoginInterceptor())
                .excludePathPatterns(
                        "/shop/**", //查询店铺信息（游客也能看）
                        "/voucher/**", //查询优惠券（游客也能看）
                        "/shop-type/**", //查询店铺类型（游客也能看
                        "/upload/**", //上传图片（可能是公开接口
                        "/blog/hot", //热门博客
                        "/user/code", //发送验证码
                        "/user/login" //用户登录
                ).order(1); //设置执行顺序为 1（数字越大越晚执行)


    }

}
