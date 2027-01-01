package io.yak.ops.multimodal.content;

import lombok.Data;

@Data
public class ChunkDraft {

    private String text;

    private String modality;

    private String locatorJson;

    private int charCount;

    private String textHash;

    private String metadataJson;
}
