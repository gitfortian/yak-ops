package io.yak.ops.multimodal.worker;

import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.multimodal.api.vo.SourceImportResultVO;
import io.yak.ops.multimodal.api.vo.SourceScanVO;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.service.MultimodalSourceService;
import io.yak.ops.multimodal.support.MultimodalConstants;
import io.yak.ops.multimodal.support.MultimodalCron;

import java.util.Date;
import java.util.List;
import java.util.Map;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class MultimodalSourceScheduler {

    private final MultimodalSourceService sourceService;
    private final MultimodalProperties properties;

    @Scheduled(fixedDelayString = "${multimodal.schedule-poll-interval-ms:30000}")
    public void tick() {
        if (!properties.isScheduleEnabled()) {
            return;
        }
        executeDueScans();
    }

    public void executeDueScans() {
        Date now = new Date();
        List<MultimodalSourcePO> due = sourceService.listDueScheduledSources(
                now, properties.getScheduleBatchSize());
        for (MultimodalSourcePO source : due) {
            Date nextCron;
            try {
                nextCron = MultimodalCron.next(source.getScheduleCron(), now);
            } catch (Exception exception) {
                log.warn("文件源定时 Cron 无效 sourceId={}: {}", source.getId(), exception.getMessage());
                Date retry = new Date(now.getTime() + 3600_000L);
                if (sourceService.claimScheduledScan(source.getId(), now, retry)) {
                    sourceService.recordScheduledScan(source.getId(), MultimodalConstants.STATUS_FAILED,
                            "Cron 配置无效: " + exception.getMessage(), null, retry);
                }
                continue;
            }
            if (!sourceService.claimScheduledScan(source.getId(), now, nextCron)) {
                continue;
            }
            try {
                SourceImportResultVO result = null;
                int pages = 0;
                boolean completed = false;
                int maxPages = Math.max(1, properties.getSchedulePagesPerRun());
                while (pages < maxPages) {
                    result = sourceService.runScheduledScan(source.getProjectCode(), source.getId());
                    if (result == null) {
                        break;
                    }
                    pages++;
                    if (!Boolean.TRUE.equals(result.getScan().getHasMore())) {
                        completed = true;
                        break;
                    }
                }
                if (result == null) {
                    sourceService.recordScheduledScan(source.getId(), "SKIPPED", "定时同步已关闭", null, null);
                    continue;
                }
                SourceScanVO scan = result.getScan();
                if (completed) {
                    String status = counter(scan.getCounters(), "failed") > 0
                            ? MultimodalConstants.STATUS_PARTIAL
                            : MultimodalConstants.STATUS_SUCCEEDED;
                    sourceService.recordScheduledScan(source.getId(), status, summary(scan),
                            scan.getLastRunId(), nextCron);
                } else {
                    Date soon = new Date(System.currentTimeMillis()
                            + Math.max(1000L, properties.getSchedulePollIntervalMs()));
                    sourceService.recordScheduledScan(source.getId(), MultimodalConstants.STATUS_RUNNING,
                            "已处理 " + scan.getPages() + " 页，继续扫描: " + summary(scan),
                            scan.getLastRunId(), soon);
                }
            } catch (Exception exception) {
                log.warn("文件源定时扫描失败 sourceId={}: {}", source.getId(), exception.getMessage());
                sourceService.recordScheduledScan(source.getId(), MultimodalConstants.STATUS_FAILED,
                        exception.getMessage(), null, nextCron);
            }
        }
    }

    private int counter(Map<String, Object> counters, String key) {
        if (counters == null) {
            return 0;
        }
        Object value = counters.get(key);
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    private String summary(SourceScanVO scan) {
        Map<String, Object> counters = scan == null ? null : scan.getCounters();
        return "对象 " + counter(counters, "objects")
                + "，导入 " + counter(counters, "imported")
                + "，跳过 " + counter(counters, "skipped")
                + "，失败 " + counter(counters, "failed")
                + "，删除 " + counter(counters, "deleted");
    }
}
