package io.yak.ops.multimodal.support;

import org.apache.commons.lang3.StringUtils;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Date;

import org.springframework.scheduling.support.CronExpression;

public final class MultimodalCron {

    private MultimodalCron() {
    }

    public static Date next(String cron, Date from) {
        String normalized = normalize(cron);
        CronExpression expression;
        try {
            expression = CronExpression.parse(normalized);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Cron 表达式无效: " + cron);
        }
        ZonedDateTime base = (from == null ? new Date() : from).toInstant().atZone(ZoneId.systemDefault());
        ZonedDateTime next = expression.next(base);
        if (next == null) {
            throw new IllegalArgumentException("Cron 表达式无法计算下一次执行时间: " + cron);
        }
        return Date.from(next.toInstant());
    }

    static String normalize(String cron) {
        String trimmed = StringUtils.trimToNull(cron);
        if (trimmed == null) {
            throw new IllegalArgumentException("Cron 表达式不能为空");
        }
        String[] fields = trimmed.split("\\s+");
        if (fields.length == 5) {
            return "0 " + trimmed;
        }
        if (fields.length != 6) {
            throw new IllegalArgumentException("Cron 表达式需为 5 段或 6 段（秒 分 时 日 月 周）");
        }
        return trimmed;
    }
}
