package io.yak.ops.multimodal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import io.yak.ops.common.CommonConfiguration;
import io.yak.ops.dao.DaoConfiguration;
import io.yak.ops.dao.entity.DataSource;
import io.yak.ops.dao.entity.MultimodalAssetPO;
import io.yak.ops.dao.entity.MultimodalDatasetPO;
import io.yak.ops.dao.entity.MultimodalJobPO;
import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.dao.repository.DataSourceDao;
import io.yak.ops.dao.repository.multimodal.MultimodalAssetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalDatasetDao;
import io.yak.ops.dao.repository.multimodal.MultimodalSourceDao;
import io.yak.ops.multimodal.api.dto.DatasetRequest;
import io.yak.ops.multimodal.api.dto.ImportRequest;
import io.yak.ops.multimodal.api.dto.ProviderRequest;
import io.yak.ops.multimodal.api.dto.SearchRequest;
import io.yak.ops.multimodal.api.dto.SourceRequest;
import io.yak.ops.multimodal.api.dto.SourceScheduleRequest;
import io.yak.ops.multimodal.api.vo.AssetVO;
import io.yak.ops.multimodal.api.vo.DatasetStatsVO;
import io.yak.ops.multimodal.api.vo.DatasetVO;
import io.yak.ops.multimodal.api.vo.ProviderVO;
import io.yak.ops.multimodal.api.vo.RunVO;
import io.yak.ops.multimodal.api.vo.SearchResponse;
import io.yak.ops.multimodal.api.vo.SourceImportResultVO;
import io.yak.ops.multimodal.api.vo.SourceScanVO;
import io.yak.ops.multimodal.api.vo.SourceVO;
import io.yak.ops.multimodal.api.vo.WorkerJobVO;
import io.yak.ops.multimodal.config.MultimodalConfiguration;
import io.yak.ops.multimodal.index.IndexChunk;
import io.yak.ops.multimodal.index.RetrievalIndex;
import io.yak.ops.multimodal.provider.AsrProvider;
import io.yak.ops.multimodal.provider.EmbeddingProvider;
import io.yak.ops.multimodal.service.MultimodalAssetService;
import io.yak.ops.multimodal.service.MultimodalDatasetService;
import io.yak.ops.multimodal.service.MultimodalJobService;
import io.yak.ops.multimodal.service.MultimodalProcessingService;
import io.yak.ops.multimodal.service.MultimodalProviderService;
import io.yak.ops.multimodal.service.MultimodalRetrievalService;
import io.yak.ops.multimodal.service.MultimodalSourceService;
import io.yak.ops.multimodal.source.FileSourceConnector;
import io.yak.ops.multimodal.source.RemoteObject;
import io.yak.ops.multimodal.source.SourceConnectorRegistry;
import io.yak.ops.multimodal.source.SourceObjectPage;
import io.yak.ops.multimodal.storage.BlobStorageService;
import io.yak.ops.multimodal.support.MultimodalConstants;
import io.yak.ops.multimodal.worker.MultimodalSourceScheduler;
import io.yak.ops.plugin.storage.api.StorageOperator;
import io.yak.ops.plugin.storage.api.local.LocalStorageOperator;
import io.yak.ops.spi.enums.DbType;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(classes = MultimodalCoreIntegrationTest.TestApp.class)
@Transactional
class MultimodalCoreIntegrationTest {

    @Autowired
    private MultimodalProviderService providerService;
    @Autowired
    private MultimodalDatasetService datasetService;
    @Autowired
    private MultimodalAssetService assetService;
    @Autowired
    private MultimodalJobService jobService;
    @Autowired
    private MultimodalProcessingService processingService;
    @Autowired
    private MultimodalRetrievalService retrievalService;
    @Autowired
    private BlobStorageService blobStorageService;
    @Autowired
    private DataSourceDao dataSourceDao;
    @Autowired
    private MultimodalDatasetDao datasetDao;
    @Autowired
    private MultimodalAssetDao assetDao;
    @Autowired
    private MultimodalSourceService sourceService;
    @Autowired
    private MultimodalSourceDao sourceDao;
    @Autowired
    private MultimodalSourceScheduler sourceScheduler;

    @MockBean
    private SourceConnectorRegistry connectorRegistry;
    @MockBean
    private RetrievalIndex retrievalIndex;
    @MockBean
    private EmbeddingProvider embeddingProvider;
    @MockBean
    private AsrProvider asrProvider;

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({CommonConfiguration.class, DaoConfiguration.class, MultimodalConfiguration.class})
    static class TestApp {

        @Bean
        StorageOperator storageOperator() throws IOException {
            return new LocalStorageOperator(Files.createTempDirectory("yak-mm-test").toString());
        }
    }

    @Test
    void uploadExtractIndexAndSearch() {
        long projectCode = 93001L;
        DataSource dataSource = new DataSource();
        dataSource.setName("doris-test");
        dataSource.setType(DbType.DORIS);
        dataSource.setUserId(1);
        dataSource.setProjectCode(projectCode);
        dataSource.setConnectionParams("{}");
        dataSource.setCreateTime(new Date());
        dataSource.setUpdateTime(new Date());
        dataSourceDao.insert(dataSource);

        ProviderRequest providerRequest = new ProviderRequest();
        providerRequest.setName("embedding-a");
        providerRequest.setType("EMBEDDING");
        providerRequest.setBaseUrl("http://127.0.0.1:9999/v1");
        providerRequest.setModel("embedding-model");
        providerRequest.setDimensions(2);
        ProviderVO provider = providerService.createProvider(projectCode, providerRequest, "tester");
        assertNotNull(provider.getId());
        assertEquals("", provider.getApiKeyMasked());

        DatasetRequest datasetRequest = new DatasetRequest();
        datasetRequest.setName("knowledge-base");
        datasetRequest.setVisibility("PRIVATE");
        datasetRequest.setIndexDataSourceId(dataSource.getId().longValue());
        datasetRequest.setEmbeddingProviderId(provider.getId());
        datasetRequest.setChunkMaxChars(50);
        datasetRequest.setChunkOverlap(5);
        DatasetVO dataset = datasetService.createDataset(projectCode, datasetRequest, "owner");
        assertNotNull(dataset.getId());

        MockMultipartFile file = new MockMultipartFile("file", "notes.txt", "text/plain",
                "hello multimodal world".getBytes(StandardCharsets.UTF_8));
        AssetVO asset = assetService.upload(projectCode, dataset.getId(), file, "owner");
        assertNotNull(asset.getId());
        assertEquals(MultimodalConstants.STATUS_PROCESSING, asset.getStatus());

        WorkerJobVO workerJob = jobService.claimWorkerJob("worker-1");
        assertNotNull(workerJob);
        assertEquals(asset.getId().longValue(), ((Number) workerJob.getPayload().get("assetId")).longValue());
        String artifactPrefix = String.valueOf(workerJob.getPayload().get("artifactPrefix"));
        String artifactKey = artifactPrefix + "content-ir.json";
        String contentIr = "{\"schemaVersion\":1,\"modality\":\"DOCUMENT\",\"segments\":[{\"type\":\"TEXT\","
                + "\"text\":\"hello multimodal world\",\"locator\":{\"pageNo\":1}}]}";
        BlobStorageService.StoredBlob blob = blobStorageService.storeBytes(
                contentIr.getBytes(StandardCharsets.UTF_8), artifactKey);
        Map<String, Object> artifact = new HashMap<>();
        artifact.put("type", "CONTENT_IR");
        artifact.put("storageKey", artifactKey);
        artifact.put("format", "json");
        artifact.put("sha256", blob.getSha256());
        artifact.put("size", blob.getSize());
        artifact.put("processor", "test-parser");
        artifact.put("processorVersion", "1");
        Map<String, Object> result = new HashMap<>();
        result.put("artifacts", Collections.singletonList(artifact));
        jobService.heartbeatWorkerJob(workerJob.getId(), "worker-1");
        jobService.completeWorkerJob(workerJob.getId(), "worker-1", result);

        AssetPOStatus status = status(projectCode, asset.getId());
        assertEquals(MultimodalConstants.STATUS_INDEXING, status.asset.getStatus());

        when(embeddingProvider.embed(any(), anyList())).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(1);
            List<List<Float>> vectors = new ArrayList<>();
            for (int i = 0; i < texts.size(); i++) {
                vectors.add(Arrays.asList(0.1f, 0.2f));
            }
            return vectors;
        });
        MultimodalJobPO enrichJob = jobService.claimCoordinatorJob("coordinator-test",
                Collections.singletonList(MultimodalConstants.JOB_ENRICH_INDEX));
        assertNotNull(enrichJob);
        Map<String, Object> enrichResult = processingService.processEnrichIndex(enrichJob);
        jobService.completeCoordinatorJob(enrichJob, "coordinator-test", enrichResult);
        assertEquals(1, enrichResult.get("chunks"));

        AssetPOStatus ready = status(projectCode, asset.getId());
        assertEquals(MultimodalConstants.STATUS_READY, ready.asset.getStatus());
        assertTrue(ready.dataset.getIndexTable().startsWith("yak_ops_mm_chunks_"));

        Mockito.verify(retrievalIndex).replaceAssetChunks(any(), any(), anyLong(), anyLong(), anyList());

        List<String> chunkIds = new ArrayList<>();
        for (MultimodalChunkRow row : assetDao.listChunksByVersion(ready.version.getId()).stream()
                .map(chunk -> new MultimodalChunkRow(chunk.getId(), chunk.getChunkNo()))
                .collect(java.util.stream.Collectors.toList())) {
            chunkIds.add("a" + asset.getId() + "-v" + ready.version.getId() + "-c" + row.chunkNo);
        }
        IndexChunk indexChunk = new IndexChunk();
        indexChunk.setChunkId(chunkIds.get(0));
        indexChunk.setAssetId(asset.getId());
        indexChunk.setVersionId(ready.version.getId());
        indexChunk.setModality("DOCUMENT");
        indexChunk.setText("hello multimodal world");
        indexChunk.setLocatorJson("{\"pageNo\":1}");
        indexChunk.setMetadataJson("{}");
        when(retrievalIndex.searchKeyword(any(), any(), anyString(), any(), any(), anyInt()))
                .thenReturn(Collections.singletonList(indexChunk));
        when(retrievalIndex.searchVector(any(), any(), anyList(), any(), any(), anyInt()))
                .thenReturn(Collections.emptyList());

        SearchRequest searchRequest = new SearchRequest();
        searchRequest.setQuery("multimodal");
        searchRequest.setMode("HYBRID");
        searchRequest.setTopK(5);
        SearchResponse response = retrievalService.search(
                projectCode, dataset.getId(), searchRequest, "owner", false);
        assertEquals("HYBRID", response.getMode());
        assertEquals(1, response.getHits().size());
        assertEquals("notes.txt", response.getHits().get(0).getAssetName());
        assertEquals(1, ((Number) response.getHits().get(0).getLocator().get("pageNo")).intValue());
        assertTrue(response.getHits().get(0).getHighlight().contains("<em>multimodal</em>"));
        assertTrue(assetDao.listChunksByVersion(ready.version.getId()).get(0).getMetadataJson().contains("modality"));

        RuntimeException denied = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> retrievalService.search(projectCode, dataset.getId(), searchRequest, "other", false));
        assertTrue(denied.getMessage().contains("无权访问"));
        assertThrows(io.yak.ops.multimodal.domain.MultimodalNotFoundException.class,
                () -> jobService.listJobs(projectCode, workerJob.getRunId(), "other", false));
        assertEquals(0, jobService.listRuns(projectCode, null, "other", false, 1, 10).getTotal());
        DatasetStatsVO stats = datasetService.getStats(projectCode, dataset.getId(), "owner", false);
        assertEquals(1L, stats.getTotalAssets());
        assertEquals(1L, stats.getReadyAssets());
        assertEquals(1L, stats.getModalityCounts().get("DOCUMENT"));
        assertTrue(stats.getTotalChunks() >= 1L);
        assertNotNull(assetService.getDownloadInfo(projectCode, asset.getId(), "owner", false).getStorageKey());
        assertEquals("DISABLED", datasetService.setEnabled(projectCode, dataset.getId(), false).getStatus());
        assertThrows(IllegalArgumentException.class,
                () -> retrievalService.search(projectCode, dataset.getId(), searchRequest, "owner", false));
        assertEquals("ACTIVE", datasetService.setEnabled(projectCode, dataset.getId(), true).getStatus());

        assetService.delete(projectCode, asset.getId(), "owner");
        assertEquals(MultimodalConstants.STATUS_DELETING,
                assetDao.queryAssetByIdAndProject(asset.getId(), projectCode).getStatus());
        MultimodalJobPO cleanupJob = jobService.claimCoordinatorJob("cleanup-test",
                Collections.singletonList(MultimodalConstants.JOB_CLEANUP));
        assertNotNull(cleanupJob);
        processingService.cleanupAsset(cleanupJob.getProjectCode(), cleanupJob.getDatasetId(),
                cleanupJob.getAssetId());
        jobService.completeCoordinatorJob(cleanupJob, "cleanup-test", new HashMap<>());
        assertNull(assetDao.queryAssetByIdAndProject(asset.getId(), projectCode));
    }

    @Test
    void retriesFailedJobsAndBatchOperations() {
        long projectCode = 93002L;
        DataSource dataSource = new DataSource();
        dataSource.setName("doris-retry-test");
        dataSource.setType(DbType.DORIS);
        dataSource.setUserId(1);
        dataSource.setProjectCode(projectCode);
        dataSource.setConnectionParams("{}");
        dataSource.setCreateTime(new Date());
        dataSource.setUpdateTime(new Date());
        dataSourceDao.insert(dataSource);
        DatasetRequest request = new DatasetRequest();
        request.setName("retry-dataset");
        request.setVisibility("PROJECT");
        request.setIndexDataSourceId(dataSource.getId().longValue());
        DatasetVO dataset = datasetService.createDataset(projectCode, request, "owner");

        MockMultipartFile file = new MockMultipartFile("file", "retry.txt", "text/plain",
                "retry content".getBytes(StandardCharsets.UTF_8));
        AssetVO asset = assetService.upload(projectCode, dataset.getId(), file, "owner");
        WorkerJobVO first = jobService.claimWorkerJob("retry-worker");
        assertNotNull(first);
        jobService.failWorkerJob(first.getId(), "retry-worker", "first failure");
        WorkerJobVO second = jobService.claimWorkerJob("retry-worker");
        assertNotNull(second);
        jobService.failWorkerJob(second.getId(), "retry-worker", "second failure");
        WorkerJobVO third = jobService.claimWorkerJob("retry-worker");
        assertNotNull(third);
        jobService.failWorkerJob(third.getId(), "retry-worker", "third failure");
        assertEquals(MultimodalConstants.STATUS_FAILED,
                assetDao.queryAssetByIdAndProject(asset.getId(), projectCode).getStatus());

        RunVO retried = jobService.retryFailedJobs(projectCode, first.getRunId(), "owner", false, "owner");
        assertNotEquals(first.getRunId(), retried.getId());
        assertEquals(1, jobService.listJobs(projectCode, retried.getId(), "owner", false).size());
        assertEquals(MultimodalConstants.STATUS_PROCESSING,
                assetDao.queryAssetByIdAndProject(asset.getId(), projectCode).getStatus());

        Map<String, Object> batchResult = assetService.batchReprocess(
                projectCode, Arrays.asList(asset.getId(), 999999L), "owner");
        assertEquals(1, batchResult.get("submitted"));
        assertEquals(1, batchResult.get("skipped"));
        Map<String, Object> deleteResult = assetService.batchDelete(
                projectCode, Collections.singletonList(asset.getId()), "owner");
        assertEquals(1, deleteResult.get("submitted"));
        assertEquals(MultimodalConstants.STATUS_DELETING,
                assetDao.queryAssetByIdAndProject(asset.getId(), projectCode).getStatus());
    }

    @Test
    void rebuildSwitchesIndexTableOnlyAfterCompletion() {
        long projectCode = 93007L;
        DataSource dataSource = new DataSource();
        dataSource.setName("doris-rebuild-test");
        dataSource.setType(DbType.DORIS);
        dataSource.setUserId(1);
        dataSource.setProjectCode(projectCode);
        dataSource.setConnectionParams("{}");
        dataSource.setCreateTime(new Date());
        dataSource.setUpdateTime(new Date());
        dataSourceDao.insert(dataSource);
        DatasetRequest datasetRequest = new DatasetRequest();
        datasetRequest.setName("rebuild-dataset");
        datasetRequest.setVisibility("PRIVATE");
        datasetRequest.setIndexDataSourceId(dataSource.getId().longValue());
        datasetRequest.setChunkMaxChars(100);
        datasetRequest.setChunkOverlap(10);
        DatasetVO dataset = datasetService.createDataset(projectCode, datasetRequest, "owner");

        RunVO run = datasetService.rebuild(projectCode, dataset.getId(), "owner");
        assertEquals(MultimodalConstants.STATUS_SUCCEEDED, run.getStatus());
        MultimodalDatasetPO rebuilt = datasetDao.queryByIdAndProject(dataset.getId(), projectCode);
        assertEquals("yak_ops_mm_chunks_" + dataset.getId() + "_2", rebuilt.getIndexTable());
        assertEquals(Integer.valueOf(2), rebuilt.getIndexGeneration());
        assertNull(rebuilt.getPendingIndexTable());

        datasetRequest.setChunkMaxChars(200);
        DatasetVO updated = datasetService.updateDataset(projectCode, dataset.getId(), datasetRequest, "owner");
        assertEquals(Integer.valueOf(200), updated.getChunkMaxChars());
        MultimodalDatasetPO afterUpdate = datasetDao.queryByIdAndProject(dataset.getId(), projectCode);
        assertEquals("yak_ops_mm_chunks_" + dataset.getId() + "_3", afterUpdate.getIndexTable());
        assertEquals(Integer.valueOf(3), afterUpdate.getIndexGeneration());
        assertNull(afterUpdate.getPendingIndexTable());
    }

    @Test
    void scheduledSourceScanImportsIncrementally() throws Exception {
        long projectCode = 93003L;
        DataSource dataSource = new DataSource();
        dataSource.setName("doris-schedule-test");
        dataSource.setType(DbType.DORIS);
        dataSource.setUserId(1);
        dataSource.setProjectCode(projectCode);
        dataSource.setConnectionParams("{}");
        dataSource.setCreateTime(new Date());
        dataSource.setUpdateTime(new Date());
        dataSourceDao.insert(dataSource);
        DatasetRequest request = new DatasetRequest();
        request.setName("schedule-dataset");
        request.setVisibility("PRIVATE");
        request.setIndexDataSourceId(dataSource.getId().longValue());
        DatasetVO dataset = datasetService.createDataset(projectCode, request, "owner");

        FileSourceConnector connector = Mockito.mock(FileSourceConnector.class);
        when(connectorRegistry.require(any())).thenReturn(connector);
        byte[] content = "scheduled content".getBytes(StandardCharsets.UTF_8);
        RemoteObject object = new RemoteObject();
        object.setKey("docs/scheduled.txt");
        object.setSize(content.length);
        object.setEtag("etag-1");
        object.setLastModified(new Date());
        SourceObjectPage page = new SourceObjectPage();
        page.setObjects(Collections.singletonList(object));
        when(connector.listPage(any(), anyString(), any(), anyInt()))
                .thenReturn(page);
        org.mockito.Mockito.doAnswer(invocation -> {
            File target = invocation.getArgument(2);
            Files.write(target.toPath(), content);
            return null;
        }).when(connector).download(any(), anyString(), any(File.class));

        SourceRequest sourceRequest = new SourceRequest();
        sourceRequest.setName("schedule-source");
        sourceRequest.setType("S3");
        sourceRequest.setBucket("bucket-a");
        sourceRequest.setAccessKey("ak");
        sourceRequest.setSecretKey("sk");
        SourceVO source = sourceService.createSource(projectCode, sourceRequest, "owner");
        assertNotNull(source.getId());

        SourceScheduleRequest schedule = new SourceScheduleRequest();
        schedule.setEnabled(true);
        schedule.setCron("0 0 2 * * *");
        schedule.setDatasetId(dataset.getId());
        schedule.setPrefix("docs");
        schedule.setMaxObjects(10);
        schedule.setDeleteMissing(false);
        SourceVO scheduled = sourceService.updateSchedule(projectCode, source.getId(), schedule, "owner");
        assertTrue(scheduled.getScheduleEnabled());
        assertNotNull(scheduled.getNextScanTime());
        assertEquals(dataset.getId(), scheduled.getScheduleDatasetId());
        assertEquals("docs", scheduled.getSchedulePrefix());

        forceDue(source.getId(), projectCode);
        sourceScheduler.executeDueScans();
        MultimodalSourcePO scanned = sourceDao.queryByIdAndProject(source.getId(), projectCode);
        assertEquals(MultimodalConstants.STATUS_SUCCEEDED, scanned.getLastScanStatus());
        assertNotNull(scanned.getLastScanRunId());
        assertTrue(scanned.getNextScanTime().after(new Date()));
        RunVO firstRun = jobService.getRun(projectCode, scanned.getLastScanRunId());
        assertEquals("SCHEDULE", firstRun.getTriggerType());
        assertEquals(1, ((Number) firstRun.getCounters().get("imported")).intValue());
        assertEquals(1, assetDao.listAssetsByDataset(projectCode, dataset.getId()).size());

        forceDue(source.getId(), projectCode);
        sourceScheduler.executeDueScans();
        scanned = sourceDao.queryByIdAndProject(source.getId(), projectCode);
        assertEquals(MultimodalConstants.STATUS_SUCCEEDED, scanned.getLastScanStatus());
        RunVO secondRun = jobService.getRun(projectCode, scanned.getLastScanRunId());
        assertNotEquals(firstRun.getId(), secondRun.getId());
        assertEquals(0, ((Number) secondRun.getCounters().get("imported")).intValue());
        assertEquals(1, ((Number) secondRun.getCounters().get("skipped")).intValue());
        assertEquals(1, assetDao.listAssetsByDataset(projectCode, dataset.getId()).size());

        datasetService.setEnabled(projectCode, dataset.getId(), false);
        forceDue(source.getId(), projectCode);
        sourceScheduler.executeDueScans();
        scanned = sourceDao.queryByIdAndProject(source.getId(), projectCode);
        assertEquals(MultimodalConstants.STATUS_FAILED, scanned.getLastScanStatus());
        assertTrue(scanned.getLastScanMessage().contains("数据集不可用"));
    }

    @Test
    void pagedSourceScanResumesAndDeletesMissingOnlyWhenComplete() throws Exception {
        long projectCode = 93004L;
        DataSource dataSource = new DataSource();
        dataSource.setName("doris-paged-test");
        dataSource.setType(DbType.DORIS);
        dataSource.setUserId(1);
        dataSource.setProjectCode(projectCode);
        dataSource.setConnectionParams("{}");
        dataSource.setCreateTime(new Date());
        dataSource.setUpdateTime(new Date());
        dataSourceDao.insert(dataSource);
        DatasetRequest datasetRequest = new DatasetRequest();
        datasetRequest.setName("paged-dataset");
        datasetRequest.setVisibility("PRIVATE");
        datasetRequest.setIndexDataSourceId(dataSource.getId().longValue());
        DatasetVO dataset = datasetService.createDataset(projectCode, datasetRequest, "owner");

        FileSourceConnector connector = Mockito.mock(FileSourceConnector.class);
        when(connectorRegistry.require(any())).thenReturn(connector);
        Map<String, byte[]> contents = new HashMap<>();
        contents.put("docs/a.txt", "alpha".getBytes(StandardCharsets.UTF_8));
        contents.put("docs/b.txt", "beta".getBytes(StandardCharsets.UTF_8));
        contents.put("docs/c.txt", "gamma".getBytes(StandardCharsets.UTF_8));
        org.mockito.Mockito.doAnswer(invocation -> {
            String key = invocation.getArgument(1);
            File target = invocation.getArgument(2);
            Files.write(target.toPath(), contents.get(key));
            return null;
        }).when(connector).download(any(), anyString(), any(File.class));
        RemoteObject a = remoteObject("docs/a.txt", "etag-a", contents.get("docs/a.txt"));
        RemoteObject b = remoteObject("docs/b.txt", "etag-b", contents.get("docs/b.txt"));
        RemoteObject c = remoteObject("docs/c.txt", "etag-c", contents.get("docs/c.txt"));
        java.util.concurrent.atomic.AtomicInteger listCalls = new java.util.concurrent.atomic.AtomicInteger();
        when(connector.listPage(any(), anyString(), any(), anyInt())).thenAnswer(invocation -> {
            int call = listCalls.getAndIncrement();
            String token = invocation.getArgument(2);
            if (call == 0) {
                return page(Arrays.asList(a, b, c), null);
            }
            if (token == null) {
                return page(Collections.singletonList(a), "page-2");
            }
            if ("page-2".equals(token)) {
                return page(Collections.singletonList(b), null);
            }
            return page(Collections.emptyList(), null);
        });

        SourceRequest sourceRequest = new SourceRequest();
        sourceRequest.setName("paged-source");
        sourceRequest.setType("S3");
        sourceRequest.setBucket("bucket-a");
        sourceRequest.setAccessKey("ak");
        sourceRequest.setSecretKey("sk");
        SourceVO source = sourceService.createSource(projectCode, sourceRequest, "owner");

        ImportRequest seedRequest = new ImportRequest();
        seedRequest.setDatasetId(dataset.getId());
        seedRequest.setPrefix("docs");
        seedRequest.setMaxObjects(10);
        SourceImportResultVO seed = sourceService.importObjects(projectCode, source.getId(), seedRequest, "owner");
        assertEquals(MultimodalConstants.STATUS_SUCCEEDED, seed.getScan().getStatus());
        assertEquals(3, ((Number) seed.getScan().getCounters().get("imported")).intValue());
        assertEquals(3, assetDao.listAssetsByDataset(projectCode, dataset.getId()).size());

        ImportRequest scanRequest = new ImportRequest();
        scanRequest.setDatasetId(dataset.getId());
        scanRequest.setPrefix("docs");
        scanRequest.setMaxObjects(2);
        scanRequest.setDeleteMissing(true);
        SourceImportResultVO firstPage = sourceService.importObjects(
                projectCode, source.getId(), scanRequest, "owner");
        assertEquals(MultimodalConstants.STATUS_RUNNING, firstPage.getScan().getStatus());
        assertTrue(firstPage.getScan().getHasMore());
        assertEquals(1, firstPage.getScan().getPages());
        assertEquals(1, ((Number) firstPage.getScan().getCounters().get("skipped")).intValue());
        MultimodalAssetPO assetC =
                assetDao.findAssetBySource(projectCode, dataset.getId(), source.getId(), "docs/c.txt");
        assertEquals(MultimodalConstants.STATUS_PROCESSING, assetC.getStatus());

        SourceImportResultVO secondPage = sourceService.resumeScan(
                projectCode, source.getId(), firstPage.getScan().getId(), "owner");
        assertEquals(MultimodalConstants.STATUS_SUCCEEDED, secondPage.getScan().getStatus());
        assertTrue(!Boolean.TRUE.equals(secondPage.getScan().getHasMore()));
        assertEquals(2, secondPage.getScan().getPages());
        assertEquals(2, ((Number) secondPage.getScan().getCounters().get("skipped")).intValue());
        assertEquals(1, ((Number) secondPage.getScan().getCounters().get("deleted")).intValue());
        assetC = assetDao.queryAssetByIdAndProject(assetC.getId(), projectCode);
        assertEquals(MultimodalConstants.STATUS_DELETING, assetC.getStatus());
        List<SourceScanVO> scans = sourceService.listScans(projectCode, source.getId(), 10);
        assertEquals(2, scans.size());
        assertEquals(MultimodalConstants.STATUS_SUCCEEDED, scans.get(0).getStatus());

        ImportRequest cancelRequest = new ImportRequest();
        cancelRequest.setDatasetId(dataset.getId());
        cancelRequest.setPrefix("docs");
        cancelRequest.setMaxObjects(1);
        SourceImportResultVO toCancel = sourceService.importObjects(
                projectCode, source.getId(), cancelRequest, "owner");
        assertTrue(toCancel.getScan().getHasMore());
        SourceScanVO cancelled = sourceService.cancelScan(
                projectCode, source.getId(), toCancel.getScan().getId());
        assertEquals(MultimodalConstants.STATUS_CANCELLED, cancelled.getStatus());
        assertTrue(!Boolean.TRUE.equals(cancelled.getHasMore()));
        assertThrows(IllegalArgumentException.class, () -> sourceService.resumeScan(
                projectCode, source.getId(), toCancel.getScan().getId(), "owner"));
    }

    @Test
    void failedScanResumeKeepsCheckpointAndMarksScanFailed() throws Exception {
        long projectCode = 93005L;
        DataSource dataSource = new DataSource();
        dataSource.setName("doris-failed-scan-test");
        dataSource.setType(DbType.DORIS);
        dataSource.setUserId(1);
        dataSource.setProjectCode(projectCode);
        dataSource.setConnectionParams("{}");
        dataSource.setCreateTime(new Date());
        dataSource.setUpdateTime(new Date());
        dataSourceDao.insert(dataSource);
        DatasetRequest datasetRequest = new DatasetRequest();
        datasetRequest.setName("failed-scan-dataset");
        datasetRequest.setVisibility("PRIVATE");
        datasetRequest.setIndexDataSourceId(dataSource.getId().longValue());
        DatasetVO dataset = datasetService.createDataset(projectCode, datasetRequest, "owner");

        FileSourceConnector connector = Mockito.mock(FileSourceConnector.class);
        when(connectorRegistry.require(any())).thenReturn(connector);
        byte[] content = "retry page".getBytes(StandardCharsets.UTF_8);
        RemoteObject first = remoteObject("docs/first.txt", "etag-first", content);
        org.mockito.Mockito.doAnswer(invocation -> {
            File target = invocation.getArgument(2);
            Files.write(target.toPath(), content);
            return null;
        }).when(connector).download(any(), anyString(), any(File.class));
        when(connector.listPage(any(), anyString(), any(), anyInt())).thenAnswer(invocation -> {
            String token = invocation.getArgument(2);
            if (token == null) {
                return page(Collections.singletonList(first), "next-page");
            }
            throw new IllegalStateException("mock list failure");
        });

        SourceRequest sourceRequest = new SourceRequest();
        sourceRequest.setName("failed-scan-source");
        sourceRequest.setType("S3");
        sourceRequest.setBucket("bucket-a");
        sourceRequest.setAccessKey("ak");
        sourceRequest.setSecretKey("sk");
        SourceVO source = sourceService.createSource(projectCode, sourceRequest, "owner");
        ImportRequest request = new ImportRequest();
        request.setDatasetId(dataset.getId());
        request.setPrefix("docs");
        request.setMaxObjects(1);
        SourceImportResultVO started = sourceService.importObjects(
                projectCode, source.getId(), request, "owner");
        assertTrue(started.getScan().getHasMore());
        assertThrows(IllegalStateException.class, () -> sourceService.resumeScan(
                projectCode, source.getId(), started.getScan().getId(), "owner"));
        SourceScanVO failed = sourceService.listScans(projectCode, source.getId(), 10).get(0);
        assertEquals(MultimodalConstants.STATUS_FAILED, failed.getStatus());
        assertEquals(1, failed.getPages());
        assertTrue(failed.getHasMore());
        assertTrue(failed.getError().contains("mock list failure"));
    }

    @Test
    void scheduledSourceScanAdvancesMultiplePagesInOneTick() throws Exception {
        long projectCode = 93006L;
        DataSource dataSource = new DataSource();
        dataSource.setName("doris-schedule-paged-test");
        dataSource.setType(DbType.DORIS);
        dataSource.setUserId(1);
        dataSource.setProjectCode(projectCode);
        dataSource.setConnectionParams("{}");
        dataSource.setCreateTime(new Date());
        dataSource.setUpdateTime(new Date());
        dataSourceDao.insert(dataSource);
        DatasetRequest datasetRequest = new DatasetRequest();
        datasetRequest.setName("schedule-paged-dataset");
        datasetRequest.setVisibility("PRIVATE");
        datasetRequest.setIndexDataSourceId(dataSource.getId().longValue());
        DatasetVO dataset = datasetService.createDataset(projectCode, datasetRequest, "owner");

        FileSourceConnector connector = Mockito.mock(FileSourceConnector.class);
        when(connectorRegistry.require(any())).thenReturn(connector);
        Map<String, byte[]> contents = new HashMap<>();
        contents.put("docs/first.txt", "first".getBytes(StandardCharsets.UTF_8));
        contents.put("docs/second.txt", "second".getBytes(StandardCharsets.UTF_8));
        org.mockito.Mockito.doAnswer(invocation -> {
            String key = invocation.getArgument(1);
            File target = invocation.getArgument(2);
            Files.write(target.toPath(), contents.get(key));
            return null;
        }).when(connector).download(any(), anyString(), any(File.class));
        RemoteObject first = remoteObject("docs/first.txt", "etag-first", contents.get("docs/first.txt"));
        RemoteObject second = remoteObject("docs/second.txt", "etag-second", contents.get("docs/second.txt"));
        when(connector.listPage(any(), anyString(), any(), anyInt())).thenAnswer(invocation -> {
            String token = invocation.getArgument(2);
            if (token == null) {
                return page(Collections.singletonList(first), "page-2");
            }
            if ("page-2".equals(token)) {
                return page(Collections.singletonList(second), null);
            }
            return page(Collections.emptyList(), null);
        });

        SourceRequest sourceRequest = new SourceRequest();
        sourceRequest.setName("schedule-paged-source");
        sourceRequest.setType("S3");
        sourceRequest.setBucket("bucket-a");
        sourceRequest.setAccessKey("ak");
        sourceRequest.setSecretKey("sk");
        SourceVO source = sourceService.createSource(projectCode, sourceRequest, "owner");
        SourceScheduleRequest schedule = new SourceScheduleRequest();
        schedule.setEnabled(true);
        schedule.setCron("0 0 2 * * *");
        schedule.setDatasetId(dataset.getId());
        schedule.setPrefix("docs");
        schedule.setMaxObjects(1);
        schedule.setDeleteMissing(false);
        sourceService.updateSchedule(projectCode, source.getId(), schedule, "owner");

        forceDue(source.getId(), projectCode);
        sourceScheduler.executeDueScans();
        MultimodalSourcePO scanned = sourceDao.queryByIdAndProject(source.getId(), projectCode);
        assertEquals(MultimodalConstants.STATUS_SUCCEEDED, scanned.getLastScanStatus());
        List<SourceScanVO> scans = sourceService.listScans(projectCode, source.getId(), 10);
        assertEquals(1, scans.size());
        assertEquals(MultimodalConstants.STATUS_SUCCEEDED, scans.get(0).getStatus());
        assertEquals(2, scans.get(0).getPages());
        assertEquals(2, ((Number) scans.get(0).getCounters().get("imported")).intValue());
        assertEquals(2, assetDao.listAssetsByDataset(projectCode, dataset.getId()).size());
        assertEquals(2, jobService.listRuns(projectCode, dataset.getId(), "owner", false, 1, 10).getTotal());
    }

    private RemoteObject remoteObject(String key, String etag, byte[] content) {
        RemoteObject object = new RemoteObject();
        object.setKey(key);
        object.setSize(content.length);
        object.setEtag(etag);
        object.setLastModified(new Date());
        return object;
    }

    private SourceObjectPage page(List<RemoteObject> objects, String nextToken) {
        SourceObjectPage page = new SourceObjectPage();
        page.setObjects(objects);
        page.setNextToken(nextToken);
        return page;
    }

    private void forceDue(long sourceId, long projectCode) {
        MultimodalSourcePO source = sourceDao.queryByIdAndProject(sourceId, projectCode);
        source.setNextScanTime(new Date(System.currentTimeMillis() - 1000L));
        sourceDao.updateById(source);
    }

    private AssetPOStatus status(long projectCode, long assetId) {
        AssetPOStatus status = new AssetPOStatus();
        status.asset = assetDao.queryAssetByIdAndProject(assetId, projectCode);
        status.version = assetDao.queryVersionById(status.asset.getCurrentVersionId());
        status.dataset = datasetDao.queryByIdAndProject(status.asset.getDatasetId(), projectCode);
        return status;
    }

    private static class AssetPOStatus {

        private MultimodalAssetPO asset;

        private io.yak.ops.dao.entity.MultimodalAssetVersionPO version;

        private MultimodalDatasetPO dataset;
    }

    private static class MultimodalChunkRow {

        private final Long id;

        private final Integer chunkNo;

        private MultimodalChunkRow(Long id, Integer chunkNo) {
            this.id = id;
            this.chunkNo = chunkNo;
        }
    }
}
