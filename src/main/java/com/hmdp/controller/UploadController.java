package com.hmdp.controller;

import com.hmdp.dto.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("upload")
public class UploadController {

    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of("image/jpeg", "image/png");
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png");

    private final Path uploadRoot;
    private final long maxSize;

    public UploadController(
            @Value("${app.upload.image-dir}") String uploadDir,
            @Value("${app.upload.max-size:5242880}") long maxSize) {
        this.uploadRoot = Path.of(uploadDir).toAbsolutePath().normalize();
        this.maxSize = maxSize;
    }

    @PostMapping("blog")
    public Result uploadImage(@RequestParam("file") MultipartFile image) {
        validateImage(image);
        String extension = extensionOf(image.getOriginalFilename());
        String identifier = UUID.randomUUID().toString();
        int hash = identifier.hashCode();
        Path relativePath = Path.of("blogs", String.valueOf(hash & 0xF), String.valueOf((hash >> 4) & 0xF),
                identifier + "." + extension);
        Path target = resolveInsideUploadRoot(relativePath.toString());
        try {
            Files.createDirectories(target.getParent());
            try (InputStream inputStream = image.getInputStream()) {
                Files.copy(inputStream, target, StandardCopyOption.REPLACE_EXISTING);
            }
            String storedName = "/" + relativePath.toString().replace('\\', '/');
            log.debug("文件上传成功，{}", storedName);
            return Result.ok(storedName);
        } catch (IOException e) {
            throw new IllegalStateException("文件上传失败", e);
        }
    }

    @DeleteMapping("/blog")
    public Result deleteBlogImg(@RequestParam("name") String filename) {
        Path file = resolveInsideUploadRoot(filename);
        try {
            if (!Files.isRegularFile(file)) {
                return Result.fail("文件不存在");
            }
            Files.delete(file);
            return Result.ok();
        } catch (IOException e) {
            throw new IllegalStateException("文件删除失败", e);
        }
    }

    private void validateImage(MultipartFile image) {
        if (image == null || image.isEmpty()) {
            throw new IllegalArgumentException("文件不能为空");
        }
        if (image.getSize() > maxSize) {
            throw new IllegalArgumentException("文件大小超出限制");
        }
        String contentType = image.getContentType();
        String extension = extensionOf(image.getOriginalFilename());
        if (!ALLOWED_CONTENT_TYPES.contains(contentType) || !ALLOWED_EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException("仅支持 JPG 和 PNG 图片");
        }
        try (InputStream inputStream = image.getInputStream()) {
            BufferedImage bufferedImage = ImageIO.read(inputStream);
            if (bufferedImage == null || bufferedImage.getWidth() < 1 || bufferedImage.getHeight() < 1) {
                throw new IllegalArgumentException("文件不是有效图片");
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("图片读取失败", e);
        }
    }

    private String extensionOf(String filename) {
        if (filename == null) {
            throw new IllegalArgumentException("文件名不能为空");
        }
        int index = filename.lastIndexOf('.');
        if (index < 0 || index == filename.length() - 1) {
            throw new IllegalArgumentException("文件扩展名无效");
        }
        return filename.substring(index + 1).toLowerCase(Locale.ROOT);
    }

    private Path resolveInsideUploadRoot(String filename) {
        String normalizedName = filename == null ? "" : filename.replace('\\', '/');
        while (normalizedName.startsWith("/")) {
            normalizedName = normalizedName.substring(1);
        }
        Path target = uploadRoot.resolve(normalizedName).normalize();
        if (!target.startsWith(uploadRoot) || target.equals(uploadRoot)) {
            throw new IllegalArgumentException("文件路径无效");
        }
        return target;
    }
}
