package io.yak.ops.multimodal.service.impl;

import io.yak.ops.common.service.BaseServiceImpl;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.entity.MultimodalProviderPO;
import io.yak.ops.dao.repository.multimodal.MultimodalDatasetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalProviderDao;
import io.yak.ops.multimodal.api.dto.ProviderRequest;
import io.yak.ops.multimodal.api.vo.ProviderVO;
import io.yak.ops.multimodal.domain.MultimodalNotFoundException;
import io.yak.ops.multimodal.provider.AsrProvider;
import io.yak.ops.multimodal.provider.AsrResult;
import io.yak.ops.multimodal.provider.EmbeddingProvider;
import io.yak.ops.multimodal.service.MultimodalProviderService;
import io.yak.ops.multimodal.support.MultimodalConstants;
import io.yak.ops.multimodal.support.MultimodalViewFactory;
import io.yak.ops.plugin.datasource.api.utils.PasswordUtils;

import org.apache.commons.lang3.StringUtils;

import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MultimodalProviderServiceImpl extends BaseServiceImpl implements MultimodalProviderService {

    private final MultimodalProviderDao providerDao;
    private final MultimodalDatasetDao datasetDao;
    private final MultimodalViewFactory viewFactory;
    private final EmbeddingProvider embeddingProvider;
    private final AsrProvider asrProvider;

    @Override
    public List<ProviderVO> listProviders(long projectCode) {
        return providerDao.listByProject(projectCode).stream()
                .map(viewFactory::toProviderVO).collect(Collectors.toList());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProviderVO createProvider(long projectCode, ProviderRequest request, String userName) {
        ValidatedProvider values = validate(projectCode, request, null);
        Date now = new Date();
        MultimodalProviderPO po = new MultimodalProviderPO();
        po.setProjectCode(projectCode);
        po.setName(values.name);
        po.setType(values.type);
        po.setProtocol("OPENAI_COMPATIBLE");
        po.setBaseUrl(values.baseUrl);
        po.setModel(values.model);
        po.setApiKey(PasswordUtils.encodePassword(request.getApiKey()));
        po.setDimensions(values.dimensions);
        po.setDescription(StringUtils.trimToNull(request.getDescription()));
        po.setOwner(userName);
        po.setCreateTime(now);
        po.setUpdateTime(now);
        providerDao.insert(po);
        return viewFactory.toProviderVO(po);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProviderVO updateProvider(long projectCode, long id, ProviderRequest request, String userName) {
        MultimodalProviderPO existing = providerDao.queryByIdAndProject(id, projectCode);
        if (existing == null) {
            throw new MultimodalNotFoundException("模型 Provider 不存在: " + id);
        }
        ValidatedProvider values = validate(projectCode, request, id);
        boolean bindingChange = !StringUtils.equalsIgnoreCase(existing.getType(), values.type)
                || !StringUtils.equals(existing.getModel(), values.model)
                || (MultimodalConstants.PROVIDER_EMBEDDING.equals(values.type)
                        && !java.util.Objects.equals(existing.getDimensions(), values.dimensions));
        if (bindingChange && isReferenced(projectCode, id)) {
            throw new IllegalArgumentException("Provider 正被数据集引用，不能修改类型、模型或向量维度");
        }
        existing.setName(values.name);
        existing.setType(values.type);
        existing.setBaseUrl(values.baseUrl);
        existing.setModel(values.model);
        if (StringUtils.isNotBlank(request.getApiKey())) {
            existing.setApiKey(PasswordUtils.encodePassword(request.getApiKey()));
        }
        existing.setDimensions(values.dimensions);
        existing.setDescription(StringUtils.trimToNull(request.getDescription()));
        existing.setUpdateTime(new Date());
        providerDao.updateById(existing);
        return viewFactory.toProviderVO(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteProvider(long projectCode, long id) {
        MultimodalProviderPO existing = providerDao.queryByIdAndProject(id, projectCode);
        if (existing == null) {
            throw new MultimodalNotFoundException("模型 Provider 不存在: " + id);
        }
        if (isReferenced(projectCode, id)) {
            throw new IllegalArgumentException("Provider 正被数据集引用，无法删除");
        }
        providerDao.deleteById(id);
    }

    @Override
    public Map<String, Object> testProvider(long projectCode, long id) {
        MultimodalProviderPO provider = requireProvider(projectCode, id, null);
        Map<String, Object> result = new HashMap<>();
        if (MultimodalConstants.PROVIDER_EMBEDDING.equals(provider.getType())) {
            List<List<Float>> vectors = embeddingProvider.embed(provider, Collections.singletonList("ping"));
            int dimensions = vectors.isEmpty() || vectors.get(0) == null ? 0 : vectors.get(0).size();
            result.put("ok", true);
            result.put("dimensions", dimensions);
            return result;
        }
        if (MultimodalConstants.PROVIDER_ASR.equals(provider.getType())) {
            AsrResult transcription = asrProvider.transcribe(provider, silentWav(), "silence.wav");
            result.put("ok", true);
            result.put("textLength", transcription.getText() == null ? 0 : transcription.getText().length());
            return result;
        }
        result.put("ok", true);
        result.put("message", "VISION Provider 已保存配置，暂无在线测试接口");
        return result;
    }

    @Override
    public MultimodalProviderPO requireProvider(long projectCode, long id, String expectedType) {
        MultimodalProviderPO provider = providerDao.queryByIdAndProject(id, projectCode);
        if (provider == null) {
            throw new MultimodalNotFoundException("模型 Provider 不存在: " + id);
        }
        if (StringUtils.isNotBlank(expectedType) && !expectedType.equalsIgnoreCase(provider.getType())) {
            throw new IllegalArgumentException("模型 Provider 类型不匹配，需要 " + expectedType);
        }
        return provider;
    }

    private boolean isReferenced(long projectCode, long providerId) {
        for (MultimodalDatasetPO dataset : datasetDao.listByProject(projectCode)) {
            if (Long.valueOf(providerId).equals(dataset.getEmbeddingProviderId())
                    || Long.valueOf(providerId).equals(dataset.getAsrProviderId())) {
                return true;
            }
        }
        return false;
    }

    private ValidatedProvider validate(long projectCode, ProviderRequest request, Long excludeId) {
        if (request == null) {
            throw new IllegalArgumentException("请求参数不能为空");
        }
        String name = StringUtils.trimToNull(request.getName());
        if (name == null) {
            throw new IllegalArgumentException("Provider 名称不能为空");
        }
        if (providerDao.existsName(projectCode, name, excludeId)) {
            throw new IllegalArgumentException("Provider 名称已存在: " + name);
        }
        String type = StringUtils.defaultIfBlank(request.getType(), "").toUpperCase(Locale.ROOT);
        if (!MultimodalConstants.PROVIDER_EMBEDDING.equals(type)
                && !MultimodalConstants.PROVIDER_ASR.equals(type)
                && !MultimodalConstants.PROVIDER_VISION.equals(type)) {
            throw new IllegalArgumentException("不支持的 Provider 类型: " + request.getType());
        }
        String baseUrl = StringUtils.trimToNull(request.getBaseUrl());
        String model = StringUtils.trimToNull(request.getModel());
        if (baseUrl == null || model == null) {
            throw new IllegalArgumentException("baseUrl 和 model 不能为空");
        }
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            throw new IllegalArgumentException("baseUrl 必须以 http:// 或 https:// 开头");
        }
        Integer dimensions = request.getDimensions();
        if (MultimodalConstants.PROVIDER_EMBEDDING.equals(type)) {
            if (dimensions == null || dimensions <= 0) {
                throw new IllegalArgumentException("Embedding Provider 必须配置向量维度 dimensions");
            }
        }
        ValidatedProvider values = new ValidatedProvider();
        values.name = name;
        values.type = type;
        values.baseUrl = baseUrl;
        values.model = model;
        values.dimensions = dimensions;
        return values;
    }

    private byte[] silentWav() {
        int sampleRate = 16000;
        int dataSize = sampleRate * 2;
        ByteArrayOutputStream output = new ByteArrayOutputStream(44 + dataSize);
        try {
            writeAscii(output, "RIFF");
            writeIntLE(output, 36 + dataSize);
            writeAscii(output, "WAVE");
            writeAscii(output, "fmt ");
            writeIntLE(output, 16);
            writeShortLE(output, 1);
            writeShortLE(output, 1);
            writeIntLE(output, sampleRate);
            writeIntLE(output, sampleRate * 2);
            writeShortLE(output, 2);
            writeShortLE(output, 16);
            writeAscii(output, "data");
            writeIntLE(output, dataSize);
            output.write(new byte[dataSize]);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
        return output.toByteArray();
    }

    private void writeAscii(ByteArrayOutputStream output, String value) {
        output.write(value.getBytes(java.nio.charset.StandardCharsets.US_ASCII), 0, value.length());
    }

    private void writeIntLE(ByteArrayOutputStream output, int value) {
        output.write(value & 0xff);
        output.write((value >> 8) & 0xff);
        output.write((value >> 16) & 0xff);
        output.write((value >> 24) & 0xff);
    }

    private void writeShortLE(ByteArrayOutputStream output, int value) {
        output.write(value & 0xff);
        output.write((value >> 8) & 0xff);
    }

    private static class ValidatedProvider {

        private String name;

        private String type;

        private String baseUrl;

        private String model;

        private Integer dimensions;
    }
}
