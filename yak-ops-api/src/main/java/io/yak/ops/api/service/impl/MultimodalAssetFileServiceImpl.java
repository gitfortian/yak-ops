package io.yak.ops.api.service.impl;

import io.yak.ops.api.service.MultimodalAssetFileService;
import io.yak.ops.multimodal.api.dto.AssetDownloadInfo;
import io.yak.ops.multimodal.service.MultimodalAssetService;
import io.yak.ops.multimodal.storage.BlobStorageService;

import org.springframework.stereotype.Service;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import javax.servlet.http.HttpServletResponse;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MultimodalAssetFileServiceImpl implements MultimodalAssetFileService {

    private final MultimodalAssetService assetService;
    private final BlobStorageService blobStorageService;

    @Override
    public void download(long projectCode, long assetId, String viewer, boolean includePrivate,
                         HttpServletResponse response) {
        AssetDownloadInfo info = assetService.getDownloadInfo(projectCode, assetId, viewer, includePrivate);
        File temp = blobStorageService.downloadToTemp(info.getStorageKey());
        try {
            String filename = URLEncoder.encode(info.getFileName() == null ? "download" : info.getFileName(),
                    StandardCharsets.UTF_8.name()).replace("+", "%20");
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentType(info.getMimeType());
            response.setContentLengthLong(temp.length());
            response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + filename);
            try (InputStream input = new FileInputStream(temp);
                    OutputStream output = response.getOutputStream()) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    if (read > 0) {
                        output.write(buffer, 0, read);
                    }
                }
                output.flush();
            }
        } catch (IOException exception) {
            throw new IllegalStateException("下载资产文件失败", exception);
        } finally {
            if (temp.exists()) {
                temp.delete();
            }
        }
    }
}
