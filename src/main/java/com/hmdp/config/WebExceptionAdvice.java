package com.hmdp.config;

import com.hmdp.dto.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 全局异常处理器
 *
 * 当你的程序在运行过程中出现错误 (异常) 时,它会自动捕获这些错误，
 * 并统一返回一个友好的错误信息给前端，而不是把一堆难看的错误代码直接暴露出去。
 */


@Slf4j
@RestControllerAdvice //作用：声明这是一个全局异常处理器
public class WebExceptionAdvice {

    @ExceptionHandler(RuntimeException.class)
    public Result handleRuntimeException(RuntimeException e) {
        log.error(e.toString(), e);
        return Result.fail("服务器异常");
    }
}
