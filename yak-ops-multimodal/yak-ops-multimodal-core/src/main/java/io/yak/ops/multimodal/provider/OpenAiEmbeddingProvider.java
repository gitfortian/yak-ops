package io.yak.ops.multimodal.provider;

import io.yak.ops.common.utils.JSONUtils;
import io.yak.ops.dao.entity.MultimodalProviderPO;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.plugin.datasource.api.utils.PasswordUtils;

import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class OpenAiEmbeddingProvider implements EmbeddingProvider {

    private final MultimodalProperties properties;

    @Override
    public List<List<Float>> embed(MultimodalProviderPO provider, List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return new ArrayList<>();
        }
        String url = StringUtils.stripEnd(provider.getBaseUrl(), "/") + "/embeddings";
        Map<String, Object> body = new HashMap<>();
        body.put("model", provider.getModel());
        body.put("input", texts);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        String apiKey = PasswordUtils.decodePassword(provider.getApiKey());
        if (StringUtils.isNotBlank(apiKey)) {
            headers.setBearerAuth(apiKey);
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        int timeout = properties.getProviderTimeoutSeconds() * 1000;
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        RestTemplate restTemplate = new RestTemplate(factory);
        try {
            ResponseEntity<String> response = restTemplate.postForEntity(
                    url, new HttpEntity<>(JSONUtils.toJsonString(body), headers), String.class);
            JsonNode root = JSONUtils.parseObject(response.getBody());
            JsonNode data = root == null ? null : root.get("data");
            if (data == null || !data.isArray()) {
                throw new IllegalStateException("Embedding 服务返回格式不正确");
            }
            List<List<Float>> vectors = new ArrayList<>(texts.size());
            for (int i = 0; i < texts.size(); i++) {
                JsonNode item = data.size() > i ? data.get(i) : null;
                JsonNode embedding = item == null ? null : item.get("embedding");
                if (embedding == null || !embedding.isArray()) {
                    throw new IllegalStateException("Embedding 服务未返回完整向量");
                }
                List<Float> vector = new ArrayList<>(embedding.size());
                for (JsonNode value : embedding) {
                    vector.add((float) value.asDouble());
                }
                vectors.add(vector);
            }
            return vectors;
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException("Embedding 服务调用失败: " + exception.getMessage(), exception);
        }
    }
}
