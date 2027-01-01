package io.yak.ops.multimodal.worker;

import io.yak.ops.dao.entity.MultimodalJobPO;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.service.MultimodalJobService;
import io.yak.ops.multimodal.service.MultimodalProcessingService;
import io.yak.ops.multimodal.support.MultimodalConstants;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class MultimodalCoordinator {

    private final MultimodalJobService jobService;
    private final MultimodalProcessingService processingService;
    private final MultimodalProperties properties;

    private final String owner = "mm-coordinator-" + UUID.randomUUID();

    @Scheduled(fixedDelayString = "${multimodal.coordinator-interval-ms:2000}")
    public void tick() {
        if (!properties.isCoordinatorEnabled()) {
            return;
        }
        try {
            jobService.requeueExpired();
        } catch (Exception exception) {
            log.warn("重排超时任务失败: {}", exception.getMessage());
        }
        List<String> jobTypes = Arrays.asList(
                MultimodalConstants.JOB_ENRICH_INDEX, MultimodalConstants.JOB_CLEANUP);
        for (int i = 0; i < properties.getCoordinatorBatchSize(); i++) {
            MultimodalJobPO job = null;
            try {
                job = jobService.claimCoordinatorJob(owner, jobTypes);
                if (job == null) {
                    break;
                }
                if (MultimodalConstants.JOB_ENRICH_INDEX.equals(job.getJobType())) {
                    Map<String, Object> result = processingService.processEnrichIndex(job);
                    jobService.completeCoordinatorJob(job, owner, result);
                } else {
                    processingService.cleanupAsset(job.getProjectCode(), job.getDatasetId(), job.getAssetId());
                    jobService.completeCoordinatorJob(job, owner, new java.util.HashMap<>());
                }
            } catch (Exception exception) {
                log.warn("多模态任务执行失败 jobId={}: {}", job == null ? null : job.getId(),
                        exception.getMessage());
                if (job != null) {
                    try {
                        jobService.failCoordinatorJob(job, owner, exception.getMessage());
                    } catch (Exception failException) {
                        log.error("记录多模态任务失败状态失败 jobId={}", job.getId(), failException);
                    }
                }
            }
        }
    }
}
