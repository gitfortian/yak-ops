package io.yak.ops.multimodal.service;

import io.yak.ops.dao.entity.MultimodalProviderPO;
import io.yak.ops.multimodal.api.dto.ProviderRequest;
import io.yak.ops.multimodal.api.vo.ProviderVO;

import java.util.List;
import java.util.Map;

public interface MultimodalProviderService {

    List<ProviderVO> listProviders(long projectCode);

    ProviderVO createProvider(long projectCode, ProviderRequest request, String userName);

    ProviderVO updateProvider(long projectCode, long id, ProviderRequest request, String userName);

    void deleteProvider(long projectCode, long id);

    Map<String, Object> testProvider(long projectCode, long id);

    MultimodalProviderPO requireProvider(long projectCode, long id, String expectedType);
}
