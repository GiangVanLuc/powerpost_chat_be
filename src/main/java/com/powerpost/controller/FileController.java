package com.powerpost.controller;

import com.powerpost.service.AvatarService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Path;
import java.time.Duration;

/**
 * Serves uploaded profile pictures. Public (see SecurityConfig): an &lt;img&gt; tag cannot send the
 * Bearer token. File names are random, and each upload gets a new name, so they can be cached.
 */
@RestController
@RequestMapping("/api/v1/files")
public class FileController {

    private final AvatarService avatarService;

    public FileController(AvatarService avatarService) {
        this.avatarService = avatarService;
    }

    @GetMapping("/avatars/{name}")
    public ResponseEntity<Resource> avatar(@PathVariable("name") String name) {
        Path path = avatarService.resolve(name);
        if (path == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(AvatarService.contentType(name)))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePublic())
                .header("X-Content-Type-Options", "nosniff")
                .body(new FileSystemResource(path));
    }
}
