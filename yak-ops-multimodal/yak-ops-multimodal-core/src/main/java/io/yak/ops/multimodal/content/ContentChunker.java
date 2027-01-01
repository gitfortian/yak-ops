package io.yak.ops.multimodal.content;

import io.yak.ops.common.utils.JSONUtils;
import io.yak.ops.multimodal.api.dto.DatasetConfig;
import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.multimodal.support.MultimodalConstants;

import org.apache.commons.lang3.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class ContentChunker {

    private final MultimodalProperties properties;

    public List<ChunkDraft> chunk(ContentIr ir, DatasetConfig config) {
        if (ir == null || ir.getSegments() == null || ir.getSegments().isEmpty()) {
            return new ArrayList<>();
        }
        int maxChars = config != null && config.getChunkMaxChars() != null && config.getChunkMaxChars() > 0
                ? config.getChunkMaxChars()
                : properties.getChunkMaxChars();
        int overlap = config != null && config.getChunkOverlap() != null && config.getChunkOverlap() >= 0
                ? Math.min(config.getChunkOverlap(), maxChars - 1)
                : Math.min(properties.getChunkOverlap(), maxChars - 1);
        String modality = StringUtils.defaultIfBlank(ir.getModality(), MultimodalConstants.MODALITY_DOCUMENT);
        List<ChunkDraft> chunks = new ArrayList<>();
        if (MultimodalConstants.MODALITY_AUDIO.equals(modality)
                || MultimodalConstants.MODALITY_VIDEO.equals(modality)) {
            chunkMedia(modality, ir.getSegments(), maxChars, overlap, chunks);
        } else {
            chunkDocument(modality, ir.getSegments(), maxChars, overlap, chunks);
        }
        return chunks;
    }

    private void chunkDocument(String modality, List<ContentIr.ContentSegment> segments,
                               int maxChars, int overlap, List<ChunkDraft> chunks) {
        StringBuilder current = new StringBuilder();
        ContentIr.Locator currentLocator = null;
        for (ContentIr.ContentSegment segment : segments) {
            String text = segmentText(segment);
            if (StringUtils.isBlank(text)) {
                continue;
            }
            if (text.length() > maxChars) {
                flush(chunks, modality, current, currentLocator);
                current.setLength(0);
                currentLocator = null;
                int step = Math.max(1, maxChars - overlap);
                for (int start = 0; start < text.length(); start += step) {
                    int end = Math.min(text.length(), start + maxChars);
                    addChunk(chunks, modality, text.substring(start, end), segment.getLocator());
                    if (end == text.length()) {
                        break;
                    }
                }
                continue;
            }
            if (current.length() > 0 && current.length() + 1 + text.length() > maxChars) {
                flush(chunks, modality, current, currentLocator);
                current.setLength(0);
                currentLocator = null;
            }
            if (current.length() > 0) {
                current.append('\n');
            }
            current.append(text);
            if (currentLocator == null) {
                currentLocator = segment.getLocator();
            }
        }
        flush(chunks, modality, current, currentLocator);
    }

    private void chunkMedia(String modality, List<ContentIr.ContentSegment> segments,
                            int maxChars, int overlap, List<ChunkDraft> chunks) {
        StringBuilder current = new StringBuilder();
        ContentIr.Locator currentLocator = null;
        for (ContentIr.ContentSegment segment : segments) {
            String text = segmentText(segment);
            if (StringUtils.isBlank(text)) {
                continue;
            }
            if (current.length() > 0 && current.length() + 1 + text.length() > maxChars) {
                flush(chunks, modality, current, currentLocator);
                current.setLength(0);
                currentLocator = null;
            }
            if (current.length() > 0) {
                current.append('\n');
            }
            current.append(text);
            currentLocator = mergeLocator(currentLocator, segment.getLocator());
        }
        flush(chunks, modality, current, currentLocator);
    }

    private ContentIr.Locator mergeLocator(ContentIr.Locator current, ContentIr.Locator next) {
        if (current == null) {
            return copyLocator(next);
        }
        if (next == null) {
            return current;
        }
        ContentIr.Locator merged = copyLocator(current);
        if (merged.getPageNo() == null) {
            merged.setPageNo(next.getPageNo());
        }
        if (merged.getTimeFromMs() == null) {
            merged.setTimeFromMs(next.getTimeFromMs());
        }
        if (next.getTimeToMs() != null) {
            merged.setTimeToMs(next.getTimeToMs() == null ? merged.getTimeToMs() : next.getTimeToMs());
        }
        return merged;
    }

    private ContentIr.Locator copyLocator(ContentIr.Locator locator) {
        if (locator == null) {
            return null;
        }
        ContentIr.Locator copy = new ContentIr.Locator();
        copy.setPageNo(locator.getPageNo());
        copy.setTimeFromMs(locator.getTimeFromMs());
        copy.setTimeToMs(locator.getTimeToMs());
        copy.setBbox(locator.getBbox());
        copy.setFrameIndex(locator.getFrameIndex());
        return copy;
    }

    private String segmentText(ContentIr.ContentSegment segment) {
        if (segment == null) {
            return null;
        }
        if (StringUtils.isNotBlank(segment.getText())) {
            return segment.getText().trim();
        }
        if (StringUtils.isNotBlank(segment.getMarkdown())) {
            return segment.getMarkdown().trim();
        }
        return null;
    }

    private void flush(List<ChunkDraft> chunks, String modality, StringBuilder current,
                       ContentIr.Locator locator) {
        if (current.length() > 0) {
            addChunk(chunks, modality, current.toString(), locator);
            current.setLength(0);
        }
    }

    private void addChunk(List<ChunkDraft> chunks, String modality, String text, ContentIr.Locator locator) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        ChunkDraft draft = new ChunkDraft();
        draft.setText(trimmed);
        draft.setModality(modality);
        draft.setCharCount(trimmed.length());
        draft.setLocatorJson(locator == null ? "{}" : JSONUtils.toJsonString(locator));
        draft.setTextHash(sha256(trimmed));
        chunks.add(draft);
    }

    public static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(hash.length * 2);
            for (byte item : hash) {
                builder.append(String.format("%02x", item));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
