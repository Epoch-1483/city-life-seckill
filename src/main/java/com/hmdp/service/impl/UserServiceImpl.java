package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.lang.UUID;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RegexUtils;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.BitFieldSubCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpSession;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static com.hmdp.utils.RedisConstants.*;
import static com.hmdp.utils.SystemConstants.USER_NICK_NAME_PREFIX;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author DriftBoat
 * @since 2026-03-10
 */
@Slf4j
@Service
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    private static final DefaultRedisScript<Long> CONSUME_LOGIN_CODE_SCRIPT;

    static {
        CONSUME_LOGIN_CODE_SCRIPT = new DefaultRedisScript<>();
        CONSUME_LOGIN_CODE_SCRIPT.setLocation(new ClassPathResource("consume_login_code.lua"));
        CONSUME_LOGIN_CODE_SCRIPT.setResultType(Long.class);
    }

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 1.发送验证码功能
     * 
     * @param phone
     * @param session
     * @return
     */
    @Override
    public Result setCode(String phone, HttpSession session) {
        // 1.校验手机号（先校验格式再限频，避免无效请求也占用限频名额）
        if (RegexUtils.isPhoneInvalid(phone)) {
            // 2.如果不符合返回错误信息
            return Result.fail("手机号格式错误！！！");
        }
        // 0.同一手机号限频：60秒内只允许发送一次
        Boolean first = stringRedisTemplate.opsForValue()
                .setIfAbsent(LOGIN_CODE_LIMIT_KEY + phone, "1", LOGIN_CODE_LIMIT_TTL, TimeUnit.SECONDS);
        if (first == null || !first) {
            return Result.fail("发送太频繁，请稍后再试");
        }
        // 3.符合，生成验证码
        String code = RandomUtil.randomNumbers(6);

        // 4.保存验证码到session
        // session.setAttribute("code",code);
        // 设置key为手机号，value为验证码，有效期为2分钟
        stringRedisTemplate.opsForValue().set(LOGIN_CODE_KEY + phone, code, LOGIN_CODE_TTL, TimeUnit.MINUTES);

        log.info("验证码已生成并保存，phone: {}", phone);

        // 返回OK
        return Result.ok();
    }

    /**
     * 2.登录注册功能业务代码
     * 
     * @param loginForm
     * @param session
     * @return
     */
    @Override
    public Result login(LoginFormDTO loginForm, HttpSession session) {
        // 1.校验手机号
        String phone = loginForm.getPhone();
        if (RegexUtils.isPhoneInvalid(phone)) {
            // 2.如果不符合返回错误信息
            return Result.fail("手机号格式错误！！！");
        }
        // 2.校验验证码
        // Object cacheCode = session.getAttribute("code"); //code最好定义为一个常量

        // 2.1从Redis获取验证码并校验
        String code = loginForm.getCode();
        Long consumed = stringRedisTemplate.execute(
                CONSUME_LOGIN_CODE_SCRIPT,
                Collections.singletonList(LOGIN_CODE_KEY + phone),
                code == null ? "" : code);
        if (consumed == null || consumed == 0) {
            // 3.不一致报错
            return Result.fail("验证码错误");
        }

        // 4.一致，根据手机号查询用户 select * from tb_user where phone ?
        User user = query().eq("phone", phone).one();

        // 5.判断用户是否存在
        if (user == null) {
            // 6.不存在，创建新用户并保存
            user = createUserWithPhone(phone);

        }

        // 7.保存用户信息到session中
        // 注意：BeanUtil是导入hutool提供的工具类
        // session.setAttribute("user", BeanUtil.copyProperties(user, UserDTO.class));

        // 7.保存用户信息到Redis中
        // 7.1随机生成token，作为登录令牌
        String token = UUID.randomUUID().toString(true);
        // 7.2将User对象转为HashMap存储

        UserDTO userDTO = BeanUtil.copyProperties(user, UserDTO.class);
        // FIXME stringRedisTemplate的key和Value都是String类型，我们把数据转换为Map时，id是Long类型，
        Map<String, Object> userMap = BeanUtil.beanToMap(userDTO, new HashMap<>(),
                CopyOptions.create()
                        .setIgnoreNullValue(true)
                        .setFieldValueEditor((fieldName, fieldValue) -> fieldValue.toString()));
        // 7.3存储
        String tokenKey = LOGIN_USER_KEY + token;
        stringRedisTemplate.opsForHash().putAll(tokenKey, userMap);
        // 7.4设置token有效期
        stringRedisTemplate.expire(tokenKey, LOGIN_USER_TTL, TimeUnit.MINUTES);

        return Result.ok(token);
    }

    @Override
    public Result logout(String token) {
        if (StrUtil.isBlank(token)) {
            return Result.ok();
        }
        stringRedisTemplate.delete(LOGIN_USER_KEY + token);
        UserHolder.removeUser();
        return Result.ok();
    }

    /**
     * 新增用户的方法
     * 
     * @param phone
     * @return
     */
    private User createUserWithPhone(String phone) {
        // 创建用户
        User user = new User();
        user.setPhone(phone);
        user.setNickName(USER_NICK_NAME_PREFIX + RandomUtil.randomString(10));
        // 保存用户
        save(user);
        return user;
    }

    @Override
    public Result sign() {
        // 1.获取当前登录用户
        Long userId = UserHolder.getUser().getId();
        // 2.获取日期
        LocalDateTime now = LocalDateTime.now();
        // 3.拼接key
        String keySuffix = now.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        String key = USER_SIGN_KEY + userId + keySuffix;
        // 4.获取今天是本月的第几天
        int dayOfMonth = now.getDayOfMonth();
        // 5.写入Redis SETBIT key offset 1
        stringRedisTemplate.opsForValue().setBit(key, dayOfMonth - 1, true);
        return Result.ok();
    }

    @Override
    public Result signCount() {
        // 1.获取当前登录用户
        Long userId = UserHolder.getUser().getId();
        // 2.获取日期
        LocalDateTime now = LocalDateTime.now();
        // 3.拼接key
        String keySuffix = now.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        String key = USER_SIGN_KEY + userId + keySuffix;
        // 4.获取今天是本月的第几天
        int dayOfMonth = now.getDayOfMonth();
        // 5.获取本月截止今天连续签到的天数，返回的是一个十进制的数字
        List<Long> result = stringRedisTemplate.opsForValue().bitField(
                key,
                BitFieldSubCommands.create()
                        .get(BitFieldSubCommands.BitFieldType.unsigned(dayOfMonth)).valueAt(0));
        if (result == null || result.isEmpty()) {
            // 没有任何签到结果
            return Result.ok(0);
        }
        Long num = result.get(0);
        if (num == null || num == 0) {
            return Result.ok(0);
        }
        int count = 0;
        // 6.循环遍历（num的最低位是今天，从今天往回数连续签到）
        while (true) {
            if ((num & 1) == 0) {
                // 0 表示未签到
                break;
            } else {
                // 1 表示已签到
                count++;
            }
            // 签到数+1
            num = num >> 1;
        }
        // 7.本月1号到今天全部签到时，连击可能延续到上月，继续从上月最后一天往前统计
        if (count == dayOfMonth) {
            LocalDateTime lastMonth = now.minusMonths(1);
            int lastDayOfMonth = lastMonth.toLocalDate().lengthOfMonth();
            List<Long> lastResult = stringRedisTemplate.opsForValue().bitField(
                    USER_SIGN_KEY + userId + lastMonth.format(DateTimeFormatter.ofPattern(":yyyyMM")),
                    BitFieldSubCommands.create()
                            .get(BitFieldSubCommands.BitFieldType.unsigned(lastDayOfMonth)).valueAt(0));
            if (lastResult != null && !lastResult.isEmpty()) {
                Long lastNum = lastResult.get(0);
                while (lastNum != null && lastNum != 0 && (lastNum & 1) == 1) {
                    count++;
                    lastNum = lastNum >> 1;
                }
            }
        }
        return Result.ok(count);
    }
}
