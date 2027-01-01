package io.yak.ops.api.interceptor;

import io.yak.ops.multimodal.config.MultimodalProperties;

import org.apache.commons.lang3.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class MultimodalWorkerTokenInterceptor implements HandlerInterceptor {

    private static final String TOKEN_HEADER = "X-Multimodal-Worker-Token";

    private final MultimodalProperties properties;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String configured = properties.getWorkerToken();
        String token = request.getHeader(TOKEN_HEADER);
        if (StringUtils.isBlank(configured) || StringUtils.isBlank(token)
                || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                        configured.getBytes(StandardCharsets.UTF_8))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return false;
        }
        return true;
    }
}
