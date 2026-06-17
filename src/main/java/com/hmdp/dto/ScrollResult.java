package com.hmdp.dto;

import lombok.Data;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * 分页查询中的滚动加载
 */
@Data
@Accessors(chain = true)
public class ScrollResult {
    private List<?> list; //当前页查询到的数据列表
    private Long minTime; //当前页数据中最小的时间戳
    private Integer offset; //偏移量
}
