package io.yak.ops.multimodal.api.vo;

import lombok.Data;

@Data
public class SourceImportResultVO {

    private SourceScanVO scan;

    private RunVO run;
}
