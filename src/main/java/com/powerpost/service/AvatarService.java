package com.powerpost.service;

import com.powerpost.dto.response.UserResponse;
import com.powerpost.entity.User;
import com.powerpost.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Stores profile pictures on the local disk (app.upload.dir/avatars) and serves them back.
 * The user's avatar_url then holds the public path {@value #PUBLIC_PREFIX}&lt;file&gt;.
 * The image type is decided from the file's first bytes, not from the name or Content-Type
 * the client claims, so only real JPEG / PNG / WebP / GIF files are kept.
 */
@Service
public class AvatarService {

    public static final String PUBLIC_PREFIX = "/api/v1/files/avatars/";
    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final Pattern FILE_NAME = Pattern.compile("^[0-9]+-[0-9a-f]{32}\\.(jpg|png|webp|gif)$");

    private final UserRepository userRepository;
    private final Path dir;

    public AvatarService(UserRepository userRepository, @Value("${app.upload.dir:uploads}") String uploadDir) throws IOException {
        this.userRepository = userRepository;
        this.dir = Path.of(uploadDir, "avatars").toAbsolutePath().normalize();
        Files.createDirectories(dir);
    }

    @Transactional
    public UserResponse upload(Long userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Choose an image to upload.");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "The image must be 5 MB or smaller.");
        }
        String ext;
        try (InputStream in = file.getInputStream()) {
            ext = imageExtension(in.readNBytes(12));
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "The file could not be read.");
        }
        if (ext == null) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_IMAGE", "Use a JPEG, PNG, WebP or GIF image.");
        }

        User user = findUser(userId);
        String name = userId + "-" + UUID.randomUUID().toString().replace("-", "") + "." + ext;
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "UPLOAD_FAILED", "The image could not be saved.");
        }
        String previous = user.getAvatarUrl();
        user.updateProfile(user.getDisplayName(), user.getBio(), PUBLIC_PREFIX + name);
        deleteIfOwned(previous);
        return UserResponse.from(user);
    }

    @Transactional
    public UserResponse remove(Long userId) {
        User user = findUser(userId);
        String previous = user.getAvatarUrl();
        user.updateProfile(user.getDisplayName(), user.getBio(), null);
        deleteIfOwned(previous);
        return UserResponse.from(user);
    }

    /** Resolves a stored avatar file, or null when the name is not one this service wrote. */
    public Path resolve(String name) {
        if (name == null || !FILE_NAME.matcher(name).matches()) return null;
        Path path = dir.resolve(name).normalize();
        return path.startsWith(dir) && Files.isRegularFile(path) ? path : null;
    }

    public static String contentType(String name) {
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".webp")) return "image/webp";
        if (name.endsWith(".gif")) return "image/gif";
        return "image/jpeg";
    }

    /** True for a URL this service produced, used to accept it in profile updates. */
    public static boolean isOwnAvatarUrl(String url) {
        return url != null && url.startsWith(PUBLIC_PREFIX) && FILE_NAME.matcher(url.substring(PUBLIC_PREFIX.length())).matches();
    }

    private void deleteIfOwned(String url) {
        if (!isOwnAvatarUrl(url)) return;
        Path old = resolve(url.substring(PUBLIC_PREFIX.length()));
        if (old != null) {
            try { Files.deleteIfExists(old); } catch (IOException ignored) { /* an orphaned file is harmless */ }
        }
    }

    private static String imageExtension(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff) return "jpg";
        if (b.length >= 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "png";
        if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') return "gif";
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "webp";
        return null;
    }

    private User findUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User was not found."));
    }
}
