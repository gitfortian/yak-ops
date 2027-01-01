package io.yak.ops.multimodal.provider;

import io.yak.ops.common.utils.JSONUtils;
import io.yak.ops.dao.entity.MultimodalProviderPO;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.plugin.datasource.api.utils.PasswordUtils;

import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.List;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class OpenAiAsrProvider implements AsrProvider {

    private final MultimodalProperties properties;

    @Override
    public AsrResult transcribe(MultimodalProviderPO provider, byte[] audio, String filename) {
        String url = StringUtils.stripEnd(provider.getBaseUrl(), "/") + "/audio/transcriptions";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        String apiKey = PasswordUtils.decodePassword(provider.getApiKey());
        if (StringUtils.isNotBlank(apiKey)) {
            headers.setBearerAuth(apiKey);
        }
        ByteArrayResource resource = new ByteArrayResource(audio) {

            @Override
            public String getFilename() {
                return StringUtils.defaultIfBlank(filename, "audio.wav");
            }
        };
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("model", provider.getModel());
        body.add("response_format", "verbose_json");
        body.add("file", resource);
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        int timeout = properties.getProviderTimeoutSeconds() * 1000;
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        RestTemplate restTemplate = new RestTemplate(factory);
        try {
            ResponseEntity<String> response = restTemplate.postForEntity(
                    url, new HttpEntity<>(body, headers), String.class);
            JsonNode root = JSONUtils.parseObject(response.getBody());
            if (root == null) {
                throw new IllegalStateException("ASR 服务返回为空");
            }
            AsrResult result = new AsrResult();
            result.setText(root.hasNonNull("text") ? root.get("text").asText() : "");
            if (root.hasNonNull("duration")) {
                result.setDurationMs(Math.round(root.get("duration").asDouble() * 1000D));
            }
            JsonNode segments = root.get("segments");
            List<AsrResult.AsrSegment> parsed = new ArrayList<>();
            if (segments != null && segments.isArray()) {
                for (JsonNode node : segments) {
                    AsrResult.AsrSegment segment = new AsrResult.AsrSegment();
                    if (node.hasNonNull("start")) {
                        segment.setStartMs(Math.round(node.get("start").asDouble() * 1000D));
                    }
                    if (node.hasNonNull("end")) {
                        segment.setEndMs(Math.round(node.get("end").asDouble() * 1000D));
                    }
                    segment.setText(node.hasNonNull("text") ? node.get("text").asText() : "");
                    parsed.add(segment);
                }
            }
            result.setSegments(parsed);
            return result;
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException("ASR 服务调用失败: " + exception.getMessage(), exception);
        }
    }
}
