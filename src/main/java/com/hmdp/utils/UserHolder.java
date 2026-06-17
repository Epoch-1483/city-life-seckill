package com.hmdp.utils;

import com.hmdp.dto.UserDTO;

/**
 * 线程隔离的用户信息存储
 * 简单来说，UserHolder 就像是一个临时储物柜，专门用来在当前请求中保存和传递用户信息
 */
public class UserHolder {

    private static final ThreadLocal<UserDTO> tl = new ThreadLocal<>();

    /**
     * 在用户登录后，把用户信息存到 ThreadLocal
     * @param user
     */
    public static void saveUser(UserDTO user){
        tl.set(user);
    }

    /**
     * 获取用户信息：在后续的业务处理中，随时可以取出当前登录用户的信息
     * 不需要每次都从数据库查询，也不需要层层传递参数
     * @return
     */
    public static UserDTO getUser(){
        return tl.get();
    }

    /**
     * 清理用户信息：请求处理完后，必须清理，防止内存泄漏
     */
    public static void removeUser(){
        tl.remove();
    }
}
