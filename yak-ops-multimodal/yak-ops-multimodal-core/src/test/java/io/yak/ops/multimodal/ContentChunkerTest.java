package io.yak.ops.multimodal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yak.ops.multimodal.api.dto.DatasetConfig;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.content.ChunkDraft;
import io.yak.ops.multimodal.content.ContentChunker;
import io.yak.ops.multimodal.content.ContentIr;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class ContentChunkerTest {

    @Test
    void chunksDocumentWithLocatorAndOverlap() {
        ContentChunker chunker = new ContentChunker(new MultimodalProperties());
        ContentIr ir = new ContentIr();
        ir.setModality("DOCUMENT");
        ContentIr.ContentSegment first = new ContentIr.ContentSegment();
        first.setType("TEXT");
        first.setText("第一页内容");
        ContentIr.Locator locator = new ContentIr.Locator();
        locator.setPageNo(1);
        first.setLocator(locator);
        ContentIr.ContentSegment second = new ContentIr.ContentSegment();
        second.setType("TEXT");
        second.setText("第二页内容");
        ir.setSegments(new ArrayList<>(Arrays.asList(first, second)));

        DatasetConfig config = new DatasetConfig();
        config.setChunkMaxChars(8);
        config.setChunkOverlap(0);
        List<ChunkDraft> chunks = chunker.chunk(ir, config);
        assertEquals(2, chunks.size());
        assertEquals("第一页内容", chunks.get(0).getText());
        assertTrue(chunks.get(0).getLocatorJson().contains("\"pageNo\":1"));
        assertFalse(chunks.get(0).getTextHash().isEmpty());
    }

    @Test
    void chunksMediaSegmentsWithTimeRange() {
        ContentChunker chunker = new ContentChunker(new MultimodalProperties());
        ContentIr ir = new ContentIr();
        ir.setModality("AUDIO");
        ContentIr.ContentSegment segment = new ContentIr.ContentSegment();
        segment.setType("AUDIO");
        segment.setText("音频转写内容");
        ContentIr.Locator locator = new ContentIr.Locator();
        locator.setTimeFromMs(1000L);
        locator.setTimeToMs(4000L);
        segment.setLocator(locator);
        ir.setSegments(new ArrayList<>(Arrays.asList(segment)));

        DatasetConfig config = new DatasetConfig();
        config.setChunkMaxChars(100);
        config.setChunkOverlap(10);
        List<ChunkDraft> chunks = chunker.chunk(ir, config);
        assertEquals(1, chunks.size());
        assertTrue(chunks.get(0).getLocatorJson().contains("\"timeFromMs\":1000"));
    }
}
