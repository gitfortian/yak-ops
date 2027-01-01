package io.yak.ops.multimodal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.yak.ops.dao.entity.MultimodalProviderPO;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.provider.AsrResult;
import io.yak.ops.multimodal.provider.OpenAiAsrProvider;
import io.yak.ops.multimodal.provider.OpenAiEmbeddingProvider;

import org.apache.commons.lang3.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class LocalOpenAiProviderTest {

    @Test
    void embedsAndTranscribesThroughLocalOpenAiGateway() throws Exception {
        String baseUrl = System.getenv("MULTIMODAL_LOCAL_MODEL_URL");
        assumeTrue(StringUtils.isNotBlank(baseUrl), "MULTIMODAL_LOCAL_MODEL_URL not set");
        String apiBase = StringUtils.removeEnd(baseUrl, "/");
        if (!apiBase.endsWith("/v1")) {
            apiBase = apiBase + "/v1";
        }
        MultimodalProperties properties = new MultimodalProperties();
        properties.setProviderTimeoutSeconds(120);

        MultimodalProviderPO embeddingPo = new MultimodalProviderPO();
        embeddingPo.setType("EMBEDDING");
        embeddingPo.setBaseUrl(apiBase);
        embeddingPo.setModel(envOrDefault("MULTIMODAL_LOCAL_EMBEDDING_MODEL", "bge-small-zh-v1.5"));
        embeddingPo.setDimensions(512);
        OpenAiEmbeddingProvider embeddingProvider = new OpenAiEmbeddingProvider(properties);
        List<List<Float>> vectors = embeddingProvider.embed(embeddingPo,
                Arrays.asList("多模态平台测试", "语音识别与向量检索"));
        assertEquals(2, vectors.size());
        assertEquals(512, vectors.get(0).size());
        assertFalse(vectors.get(0).contains(Float.NaN));

        String samplePath = System.getenv("MULTIMODAL_LOCAL_ASR_SAMPLE");
        assumeTrue(StringUtils.isNotBlank(samplePath), "MULTIMODAL_LOCAL_ASR_SAMPLE not set");
        Path wav = Paths.get(samplePath);
        assumeTrue(Files.isRegularFile(wav), "ASR sample does not exist: " + samplePath);
        MultimodalProviderPO asrPo = new MultimodalProviderPO();
        asrPo.setType("ASR");
        asrPo.setBaseUrl(apiBase);
        asrPo.setModel(envOrDefault("MULTIMODAL_LOCAL_ASR_MODEL", "whisper-tiny"));
        OpenAiAsrProvider asrProvider = new OpenAiAsrProvider(properties);
        AsrResult result = asrProvider.transcribe(asrPo, Files.readAllBytes(wav), "sample_en.wav");
        assertNotNull(result);
        assertTrue(StringUtils.containsIgnoreCase(result.getText(), "multimodal"));
        assertTrue(result.getDurationMs() != null && result.getDurationMs() > 0);
        assertFalse(result.getSegments() == null || result.getSegments().isEmpty());
    }

    private String envOrDefault(String name, String fallback) {
        String value = System.getenv(name);
        return StringUtils.isBlank(value) ? fallback : value;
    }
}
