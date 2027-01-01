package io.yak.ops.multimodal.storage;

import io.yak.ops.multimodal.config.MultimodalProperties;
import io.yak.ops.plugin.storage.api.StorageOperator;

import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import lombok.Data;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class BlobStorageService {

    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z0-9._\\-/]+");

    private final StorageOperator storageOperator;
    private final MultimodalProperties properties;

    public String resolve(String logicalKey) {
        validateKey(logicalKey);
        String base = StringUtils.stripEnd(storageOperator.getStorageBaseDirectory(), "/\\");
        return base + "/" + logicalKey.replace('\\', '/');
    }

    public void validateKey(String logicalKey) {
        if (StringUtils.isBlank(logicalKey) || !KEY_PATTERN.matcher(logicalKey).matches()
                || logicalKey.contains("..") || logicalKey.startsWith("/")) {
            throw new IllegalArgumentException("非法的存储键");
        }
    }

    public StoredBlob store(InputStream input, String logicalKey) {
        validateKey(logicalKey);
        File temp = null;
        try {
            temp = File.createTempFile("yak-mm-", ".tmp");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long size = 0L;
            byte[] buffer = new byte[8192];
            try (FileOutputStream output = new FileOutputStream(temp)) {
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    if (read == 0) {
                        continue;
                    }
                    size += read;
                    if (size > properties.getMaxUploadBytes()) {
                        throw new IllegalArgumentException("文件超过大小限制: " + properties.getMaxUploadBytes());
                    }
                    digest.update(buffer, 0, read);
                    output.write(buffer, 0, read);
                }
            }
            String resolved = resolve(logicalKey);
            storageOperator.upload(temp.getAbsolutePath(), resolved, true, true);
            StoredBlob blob = new StoredBlob();
            blob.setKey(logicalKey);
            blob.setSize(size);
            blob.setSha256(toHex(digest.digest()));
            return blob;
        } catch (IOException | NoSuchAlgorithmException exception) {
            throw new IllegalStateException("文件写入存储失败: " + exception.getMessage(), exception);
        } finally {
            if (temp != null && temp.exists()) {
                deleteQuietly(temp);
            }
        }
    }

    public StoredBlob storeBytes(byte[] content, String logicalKey) {
        return store(new java.io.ByteArrayInputStream(content), logicalKey);
    }

    public byte[] readBytes(String logicalKey) {
        File temp = downloadToTemp(logicalKey);
        try {
            return Files.readAllBytes(temp.toPath());
        } catch (IOException exception) {
            throw new IllegalStateException("读取文件失败: " + exception.getMessage(), exception);
        } finally {
            deleteQuietly(temp);
        }
    }

    public String readString(String logicalKey) {
        return new String(readBytes(logicalKey), StandardCharsets.UTF_8);
    }

    public File downloadToTemp(String logicalKey) {
        validateKey(logicalKey);
        try {
            File temp = File.createTempFile("yak-mm-read-", ".tmp");
            storageOperator.download(resolve(logicalKey), temp.getAbsolutePath(), true);
            return temp;
        } catch (IOException exception) {
            throw new IllegalStateException("读取临时文件失败: " + exception.getMessage(), exception);
        }
    }

    public boolean exists(String logicalKey) {
        validateKey(logicalKey);
        return storageOperator.exists(resolve(logicalKey));
    }

    public void delete(String logicalKey) {
        validateKey(logicalKey);
        storageOperator.delete(resolve(logicalKey), true);
    }

    private static String toHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(String.format("%02x", value));
        }
        return builder.toString();
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            file.delete();
        }
    }

    @Data
    public static class StoredBlob {

        private String key;

        private String sha256;

        private long size;
    }
}
