package io.yak.ops.multimodal.worker;

import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.multimodal.api.vo.RunVO;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.service.MultimodalSourceService;
import io.yak.ops.multimodal.support.MultimodalConstants;
import io.yak.ops.multimodal.support.MultimodalCron;

import java.util.Date;
import java.util.List;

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
            Date nextScanTime;
            try {
                nextScanTime = MultimodalCron.next(source.getScheduleCron(), now);
            } catch (Exception exception) {
                log.warn("文件源定时 Cron 无效 sourceId={}: {}", source.getId(), exception.getMessage());
                Date retry = new Date(now.getTime() + 3600_000L);
                if (sourceService.claimScheduledScan(source.getId(), now, retry)) {
                    sourceService.recordScheduledScan(source.getId(), MultimodalConstants.STATUS_FAILED,
                            "Cron 配置无效: " + exception.getMessage(), null);
                }
                continue;
            }
            if (!sourceService.claimScheduledScan(source.getId(), now, nextScanTime)) {
                continue;
            }
            try {
                RunVO run = sourceService.runScheduledScan(source.getProjectCode(), source.getId());
                if (run == null) {
                    sourceService.recordScheduledScan(source.getId(), "SKIPPED", "定时同步已关闭", null);
                    continue;
                }
                int failed = counter(run, "failed");
                String status = failed > 0
                        ? MultimodalConstants.STATUS_PARTIAL
                        : MultimodalConstants.STATUS_SUCCEEDED;
                sourceService.recordScheduledScan(source.getId(), status, summary(run), run.getId());
            } catch (Exception exception) {
                log.warn("文件源定时扫描失败 sourceId={}: {}", source.getId(), exception.getMessage());
                sourceService.recordScheduledScan(source.getId(), MultimodalConstants.STATUS_FAILED,
                        exception.getMessage(), null);
            }
        }
    }

    private int counter(RunVO run, String key) {
        if (run == null || run.getCounters() == null) {
            return 0;
        }
        Object value = run.getCounters().get(key);
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    private String summary(RunVO run) {
        return "对象 " + counter(run, "objects")
                + "，导入 " + counter(run, "imported")
                + "，跳过 " + counter(run, "skipped")
                + "，失败 " + counter(run, "failed")
                + "，删除 " + counter(run, "deleted");
    }
}
