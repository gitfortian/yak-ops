package io.yak.ops.multimodal.content;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import lombok.Data;

@Data
public class ContentIr {

    private Integer schemaVersion;

    private String modality;

    private Map<String, Object> metadata;

    private List<ContentSegment> segments = new ArrayList<>();

    @Data
    public static class ContentSegment {

        private String type;

        private String text;

        private String markdown;

        private Locator locator;

        private Map<String, Object> metadata;
    }

    @Data
    public static class Locator {

        private Integer pageNo;

        private Long timeFromMs;

        private Long timeToMs;

        private List<Double> bbox;

        private Integer frameIndex;
    }
}
