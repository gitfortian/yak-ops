package io.yak.ops.multimodal.provider;

import java.util.ArrayList;
import java.util.List;

import lombok.Data;

@Data
public class AsrResult {

    private String text;

    private Long durationMs;

    private List<AsrSegment> segments = new ArrayList<>();

    @Data
    public static class AsrSegment {

        private Long startMs;

        private Long endMs;

        private String text;
    }
}
