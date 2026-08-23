package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.dto.ScrollResult;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.entity.Follow;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.IBlogService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IFollowService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.hmdp.utils.RedisConstants.BLOG_LIKED_KEY;
import static com.hmdp.utils.RedisConstants.FEED_KEY;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author DriftBoat
 * @since 2026-03-22
 */
@Service
public class BlogServiceImpl extends ServiceImpl<BlogMapper, Blog> implements IBlogService {

    @Resource
    private IUserService iuserService;

    @Resource
    private IFollowService iFollowService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 查询博客信息
     *
     * @param blog
     */
    private void queryBlogUser(Blog blog) {
        Long userId = blog.getUserId();
        User user = iuserService.getById(userId);
        blog.setName(user.getNickName());
        blog.setIcon(user.getIcon());
    }

    /**
     * 批量装配博客作者信息，避免列表页对每个博客单独查询一次用户（N+1）
     *
     * @param blogs
     */
    private void queryBlogUsers(List<Blog> blogs) {
        if (blogs == null || blogs.isEmpty()) {
            return;
        }
        List<Long> userIds = blogs.stream().map(Blog::getUserId).distinct().collect(Collectors.toList());
        Map<Long, User> userMap = iuserService.listByIds(userIds).stream()
                .collect(Collectors.toMap(User::getId, user -> user));
        for (Blog blog : blogs) {
            User user = userMap.get(blog.getUserId());
            if (user != null) {
                blog.setName(user.getNickName());
                blog.setIcon(user.getIcon());
            }
        }
    }

    /**
     * 查询热门博客
     * 
     * @param current
     * @return
     */
    @Override
    public Result queryHotBlog(Integer current) {

        // 根据用户查询
        Page<Blog> page = query()
                .orderByDesc("liked")
                .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));
        // 获取当前页数据
        List<Blog> records = page.getRecords();

        // 批量查询用户，避免N+1；再补充点赞状态
        this.queryBlogUsers(records);
        records.forEach(this::isBlogLiked);
        return Result.ok(records);

    }

    /**
     * 查询博客详情
     * 
     * @param id
     * @return
     */
    @Override
    public Result queryBlogById(Long id) {
        // 1.查询blog
        Blog blog = getById(id);
        if (blog == null) {
            return Result.fail("笔记不存在！");
        }
        // 2.查询blog有关的用户
        queryBlogUser(blog);
        // 3.查询blog是否被点赞
        isBlogLiked(blog);
        return Result.ok(blog);
    }

    /**
     * 判断当前登录用户是否已经点赞
     * 
     * @param blog
     */
    private void isBlogLiked(Blog blog) {
        // 1.获取登录用户
        UserDTO user = UserHolder.getUser();
        if (user == null) {
            blog.setIsLike(false);
            return;
        }
        Long userId = user.getId();
        // 2.判断当前登录用户是否已经点赞
        String key = BLOG_LIKED_KEY + blog.getId();
        // StringRedisTemplate 提供的一个方法，用于判断某个元素是否存在于 Redis 的 Set 集合中
        Double score = stringRedisTemplate.opsForZSet().score(key, userId.toString());
        blog.setIsLike(score != null);
    }

    /**
     * 点赞
     * 
     * @param id
     * @return
     */
    @Override
    public Result likeBlog(Long id) {
        // 1.获取登录用户
        Long userId = UserHolder.getUser().getId();
        // 2.判断当前登录用户是否已经点赞
        String key = BLOG_LIKED_KEY + id;
        // StringRedisTemplate 提供的一个方法，用于判断某个元素是否存在于 Redis 的 Set 集合中
        Double score = stringRedisTemplate.opsForZSet().score(key, userId.toString());
        if (score == null) {
            // 3.如果为点赞，可以点赞
            // 3.1数据库点赞数加一
            boolean isSuccess = update().setSql("liked = liked + 1").eq("id", id).update();
            // 3.2保存用户到Redis的Set集合
            if (isSuccess) {
                stringRedisTemplate.opsForZSet().add(key, userId.toString(), System.currentTimeMillis());
                // ZSet只服务Top5点赞排行，保留最近1000条点赞记录，防止无限增长
                stringRedisTemplate.opsForZSet().removeRange(key, 0, -1001);
            }
        } else {
            // 4.如果已经点赞，取消点赞
            // 4.1数据库点赞数减一
            boolean isSuccess = update().setSql("liked = liked - 1").eq("id", id).gt("liked", 0).update();
            // 4.2把用户从Redis的Set集合中移除
            if (isSuccess) {
                stringRedisTemplate.opsForZSet().remove(key, userId.toString());
            }
        }
        return Result.ok();
    }

    /**
     * 查看点赞列表
     * 
     * @param id
     * @return
     */
    @Override
    public Result queryBlogLikes(Long id) {
        String key = BLOG_LIKED_KEY + id;
        // 1.查询 top5 的点赞用户 zrange key 0 4
        Set<String> top5 = stringRedisTemplate.opsForZSet().range(key, 0, 4);
        if (top5 == null || top5.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }

        // 2.解析出其中的用户 ID，并保持 Redis 中的顺序（即点赞时间顺序）
        List<Long> ids = top5.stream().map(Long::valueOf).collect(Collectors.toList());

        // 3.根据用户 ID 批量查询用户信息，并在SQL中按Redis给出的顺序排序（即点赞时间顺序）
        List<UserDTO> userDTOS = iuserService.query()
                .in("id", ids)
                .last("ORDER BY FIELD(id," + StrUtil.join(",", ids) + ")")
                .list()
                .stream()
                .map(user -> BeanUtil.copyProperties(user, UserDTO.class))
                .collect(Collectors.toList());

        // 返回
        return Result.ok(userDTOS);
    }

    /**
     * 保存笔记
     * 
     * @param blog
     * @return
     */
    @Override
    public Result saveBlog(Blog blog) {
        // 1.获取登录用户（博主）
        UserDTO user = UserHolder.getUser();
        blog.setUserId(user.getId());
        // 2.保存探店博文
        boolean isSuccess = save(blog);
        if (!isSuccess) {
            return Result.fail("新增笔记失败！");
        }
        // 3.查询博主的所有粉丝 select * from tb_follow where follow_user_id = ?
        List<Follow> follows = iFollowService.query().eq("follow_user_id", user.getId()).list();
        // 4.推送笔记的ID给所有粉丝
        for (Follow follow : follows) {
            // 获取粉丝的ID
            Long userId = follow.getUserId();
            // 推送给粉丝
            String key = FEED_KEY + userId;
            // opsForZSet() - 操作有序集合（Sorted Set）
            stringRedisTemplate.opsForZSet().add(key, blog.getId().toString(), System.currentTimeMillis());
            // 收件箱只保留最近100条，防止无限增长；更早的笔记通过博主主页翻页查看
            stringRedisTemplate.opsForZSet().removeRange(key, 0, -101);
        }
        // 4.返回id
        return Result.ok(blog.getId());

        /*
         * 
         * // 前端代码示例
         * axios.post('/blog', blogData).then(response => {
         * const blogId = response.data; // 获取后端返回的 ID
         * 
         * // 立即跳转到这篇笔记的详情页
         * window.location.href = `/blog/detail/${blogId}`;
         * });
         * 
         */
    }

    /**
     * 查询当前用户所关注的博主的最新笔记
     * 
     * @param max
     * @param offset
     * @return
     */
    @Override
    public Result queryBlogOfFollow(Long max, Integer offset) {
        // 1.获取当前用户
        Long userId = UserHolder.getUser().getId();

        // 2.查询收件箱 ZREVRANGEBYSCORE key Max Min LIMIT offset count
        String key = FEED_KEY + userId; // 当前用户的"收件箱"key，存储了关注用户发布的博客 ID
        Set<ZSetOperations.TypedTuple<String>> typedTuples = stringRedisTemplate.opsForZSet()
                .reverseRangeByScoreWithScores(key, 0, max, offset, 2);

        // 3.非空判断
        if (typedTuples == null || typedTuples.isEmpty()) {
            return Result.ok();
        }

        // 4.解析数据
        List<Long> ids = new ArrayList<>(typedTuples.size());
        long minTime = 0;
        int offsetCount = 1;
        for (ZSetOperations.TypedTuple<String> typedTuple : typedTuples) {
            // 获取ID
            ids.add(Long.valueOf(typedTuple.getValue()));
            // 获取分数（时间戳）
            Long time = typedTuple.getScore().longValue();
            if (time == minTime) {
                offsetCount++; // 如果时间戳相同，偏移量+1
            } else {
                minTime = time; // 记录最新的最小时间
                offsetCount = 1; // 重置偏移量
            }
        }
        // 5.根据ID查询blog
        String idStr = StrUtil.join(",", ids); // 假设 ids = [100, 99],则 idStr = "100,99"
        List<Blog> blogs = query()
                .in("id", ids) // WHERE id IN (100, 99)
                .last("ORDER BY FIELD(id," + idStr + ")")
                .list();

        // 补充博客关联信息（批量装配用户，避免N+1）
        this.queryBlogUsers(blogs);
        blogs.forEach(this::isBlogLiked);

        // 6.封装并返回
        ScrollResult result = new ScrollResult();
        result.setList(blogs)
                .setOffset(offsetCount)
                .setMinTime(minTime);

        return Result.ok(result);
    }

}
