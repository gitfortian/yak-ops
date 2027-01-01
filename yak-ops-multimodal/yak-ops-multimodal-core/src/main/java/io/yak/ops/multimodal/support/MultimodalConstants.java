package io.yak.ops.multimodal.support;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class MultimodalConstants {

    public static final String MODALITY_DOCUMENT = "DOCUMENT";
    public static final String MODALITY_IMAGE = "IMAGE";
    public static final String MODALITY_AUDIO = "AUDIO";
    public static final String MODALITY_VIDEO = "VIDEO";

    public static final String JOB_EXTRACT = "EXTRACT";
    public static final String JOB_ENRICH_INDEX = "ENRICH_INDEX";
    public static final String JOB_CLEANUP = "CLEANUP";

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_PARTIAL = "PARTIAL";
    public static final String STATUS_PROCESSING = "PROCESSING";
    public static final String STATUS_INDEXING = "INDEXING";
    public static final String STATUS_READY = "READY";
    public static final String STATUS_DELETING = "DELETING";
    public static final String STATUS_DELETED = "DELETED";
    public static final String STATUS_ACTIVE = "ACTIVE";

    public static final String STATUS_CANCELLED = "CANCELLED";

    public static final String PROVIDER_EMBEDDING = "EMBEDDING";
    public static final String PROVIDER_ASR = "ASR";
    public static final String PROVIDER_VISION = "VISION";

    public static final String SOURCE_S3 = "S3";
    public static final String SOURCE_OSS = "OSS";

    public static final String ARTIFACT_CONTENT_IR = "CONTENT_IR";
    public static final String ARTIFACT_AUDIO_WAV = "AUDIO_WAV";

    private static final Set<String> DOCUMENT_EXTENSIONS = new HashSet<>(java.util.Arrays.asList(
            "pdf", "docx", "pptx", "xlsx", "txt", "md", "markdown", "html", "htm", "csv", "json", "xml"));

    private static final Set<String> IMAGE_EXTENSIONS = new HashSet<>(java.util.Arrays.asList(
            "png", "jpg", "jpeg", "gif", "bmp", "tif", "tiff", "webp"));

    private static final Set<String> AUDIO_EXTENSIONS = new HashSet<>(java.util.Arrays.asList(
            "mp3", "wav", "m4a", "flac", "ogg", "aac"));

    private static final Set<String> VIDEO_EXTENSIONS = new HashSet<>(java.util.Arrays.asList(
            "mp4", "mov", "mkv", "webm", "avi"));

    private static final Map<String, String> MIME_TYPES = new HashMap<>();

    static {
        MIME_TYPES.put("pdf", "application/pdf");
        MIME_TYPES.put("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        MIME_TYPES.put("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation");
        MIME_TYPES.put("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        MIME_TYPES.put("txt", "text/plain");
        MIME_TYPES.put("md", "text/markdown");
        MIME_TYPES.put("markdown", "text/markdown");
        MIME_TYPES.put("html", "text/html");
        MIME_TYPES.put("htm", "text/html");
        MIME_TYPES.put("csv", "text/csv");
        MIME_TYPES.put("json", "application/json");
        MIME_TYPES.put("xml", "application/xml");
        MIME_TYPES.put("png", "image/png");
        MIME_TYPES.put("jpg", "image/jpeg");
        MIME_TYPES.put("jpeg", "image/jpeg");
        MIME_TYPES.put("gif", "image/gif");
        MIME_TYPES.put("bmp", "image/bmp");
        MIME_TYPES.put("tif", "image/tiff");
        MIME_TYPES.put("tiff", "image/tiff");
        MIME_TYPES.put("webp", "image/webp");
        MIME_TYPES.put("mp3", "audio/mpeg");
        MIME_TYPES.put("wav", "audio/wav");
        MIME_TYPES.put("m4a", "audio/mp4");
        MIME_TYPES.put("flac", "audio/flac");
        MIME_TYPES.put("ogg", "audio/ogg");
        MIME_TYPES.put("aac", "audio/aac");
        MIME_TYPES.put("mp4", "video/mp4");
        MIME_TYPES.put("mov", "video/quicktime");
        MIME_TYPES.put("mkv", "video/x-matroska");
        MIME_TYPES.put("webm", "video/webm");
        MIME_TYPES.put("avi", "video/x-msvideo");
    }

    private MultimodalConstants() {
    }

    public static String extension(String filename) {
        if (filename == null) {
            return "";
        }
        int index = filename.lastIndexOf('.');
        if (index < 0 || index == filename.length() - 1) {
            return "";
        }
        return filename.substring(index + 1).toLowerCase(Locale.ROOT);
    }

    public static String modality(String extension) {
        String normalized = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        if (DOCUMENT_EXTENSIONS.contains(normalized)) {
            return MODALITY_DOCUMENT;
        }
        if (IMAGE_EXTENSIONS.contains(normalized)) {
            return MODALITY_IMAGE;
        }
        if (AUDIO_EXTENSIONS.contains(normalized)) {
            return MODALITY_AUDIO;
        }
        if (VIDEO_EXTENSIONS.contains(normalized)) {
            return MODALITY_VIDEO;
        }
        return null;
    }

    public static String mimeType(String extension) {
        String extensionValue = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        return MIME_TYPES.get(extensionValue);
    }

    public static Set<String> supportedExtensions() {
        Set<String> result = new HashSet<>();
        result.addAll(DOCUMENT_EXTENSIONS);
        result.addAll(IMAGE_EXTENSIONS);
        result.addAll(AUDIO_EXTENSIONS);
        result.addAll(VIDEO_EXTENSIONS);
        return Collections.unmodifiableSet(result);
    }
}
