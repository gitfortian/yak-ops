package io.yak.ops.api.service;

import javax.servlet.http.HttpServletResponse;

public interface MultimodalAssetFileService {

    void download(long projectCode, long assetId, String viewer, boolean includePrivate,
                  HttpServletResponse response);
}
