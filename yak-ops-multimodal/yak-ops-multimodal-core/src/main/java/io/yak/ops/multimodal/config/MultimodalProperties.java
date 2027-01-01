package io.yak.ops.multimodal.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Data;

@Data
@Component
@ConfigurationProperties(prefix = "multimodal")
public class MultimodalProperties {

    private boolean coordinatorEnabled = true;

    private long coordinatorIntervalMs = 2000L;

    private int coordinatorBatchSize = 5;

    private boolean scheduleEnabled = true;

    private long schedulePollIntervalMs = 30000L;

    private int scheduleBatchSize = 5;

    private int workerLeaseSeconds = 300;

    private int maxJobAttempts = 3;

    @Value("${MULTIMODAL_WORKER_TOKEN:${multimodal.worker-token:}}")
    private String workerToken = "";

    private long maxUploadBytes = 512L * 1024L * 1024L;

    private int maxAssetsPerDataset = 10000;

    private int maxBatchSize = 200;

    private int chunkMaxChars = 1200;

    private int chunkOverlap = 150;

    private int embeddingBatchSize = 16;

    private int providerTimeoutSeconds = 60;

    private int retrievalCandidateLimit = 200;

    private int maxObjectsPerImport = 200;

    private int maxObjectsPerPage = 1000;

    private int schedulePagesPerRun = 10;

    private String defaultSensitivity = "INTERNAL";
}
