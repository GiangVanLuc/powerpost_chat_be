package com.powerpost.realtime;

import com.powerpost.entity.User;
import com.powerpost.enums.AccountStatus;
import com.powerpost.repository.UserRepository;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Authenticates the WebSocket upgrade request (doc 09: "WebSocket CONNECT phải authenticate").
 *
 * <p>Browsers cannot put an Authorization header on {@code new WebSocket(url)}, so the frontend sends
 * the access token as {@code /ws?token=...}. The token is checked with the same JwtDecoder as REST
 * (signature, expiry, issuer). On success the user id and username are stored in the session
 * attributes, and every later frame on this connection is trusted to come from that user. On failure
 * the upgrade is refused with HTTP 401 and no WebSocket is opened.
 */
@Component
public class JwtHandshakeInterceptor implements HandshakeInterceptor {

    public static final String USER_ID = "userId";
    public static final String USERNAME = "username";

    private final JwtDecoder jwtDecoder;
    private final UserRepository userRepository;

    public JwtHandshakeInterceptor(JwtDecoder jwtDecoder, UserRepository userRepository) {
        this.jwtDecoder = jwtDecoder;
        this.userRepository = userRepository;
    }

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes
    ) {
        String token = extractToken(request);
        if (token == null || token.isBlank()) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }

        Long userId;
        try {
            Jwt jwt = jwtDecoder.decode(token);
            userId = Long.valueOf(jwt.getSubject());
        } catch (JwtException | NumberFormatException exception) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }

        // The token may still be valid for a few minutes after an account was locked.
        User user = userRepository.findById(userId).orElse(null);
        if (user == null || user.getAccountStatus() != AccountStatus.ACTIVE) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }

        attributes.put(USER_ID, user.getId());
        attributes.put(USERNAME, user.getUsername());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler, Exception exception) {
        // Nothing to do.
    }

    private static String extractToken(ServerHttpRequest request) {
        String fromQuery = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("token");
        if (fromQuery != null) {
            return UriUtils.decode(fromQuery, StandardCharsets.UTF_8);
        }
        String header = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith("Bearer ")) {
            return header.substring("Bearer ".length());
        }
        return null;
    }
}
