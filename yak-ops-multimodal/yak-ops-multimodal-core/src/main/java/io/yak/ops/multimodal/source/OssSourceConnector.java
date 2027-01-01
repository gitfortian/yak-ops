package io.yak.ops.multimodal.source;

import io.yak.ops.dao.entity.MultimodalSourcePO;
import io.yak.ops.multimodal.support.MultimodalConstants;
import io.yak.ops.plugin.datasource.api.utils.PasswordUtils;

import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.model.ListObjectsRequest;
import com.aliyun.oss.model.OSSObject;
import com.aliyun.oss.model.OSSObjectSummary;
import com.aliyun.oss.model.ObjectListing;

@Component
public class OssSourceConnector implements FileSourceConnector {

    @Override
    public String type() {
        return MultimodalConstants.SOURCE_OSS;
    }

    @Override
    public void test(MultimodalSourcePO source) {
        OSS client = client(source);
        try {
            if (!client.doesBucketExist(source.getBucket())) {
                throw new IllegalStateException("OSS Bucket 不存在或无访问权限: " + source.getBucket());
            }
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException("OSS 连接测试失败: " + exception.getMessage(), exception);
        } finally {
            client.shutdown();
        }
    }

    @Override
    public SourceObjectPage listPage(MultimodalSourcePO source, String prefix, String continuationToken,
                                     int limit) {
        OSS client = client(source);
        try {
            int pageSize = Math.max(1, Math.min(1000, limit));
            String marker = StringUtils.trimToNull(continuationToken);
            while (true) {
                ListObjectsRequest request = new ListObjectsRequest(source.getBucket());
                request.setPrefix(StringUtils.defaultString(prefix));
                request.setMaxKeys(pageSize);
                if (marker != null) {
                    request.setMarker(marker);
                }
                ObjectListing listing = client.listObjects(request);
                List<RemoteObject> objects = new ArrayList<>();
                String lastKey = null;
                for (OSSObjectSummary summary : listing.getObjectSummaries()) {
                    if (StringUtils.isNotBlank(summary.getKey())) {
                        lastKey = summary.getKey();
                    }
                    if (summary.getKey() != null && summary.getKey().endsWith("/")) {
                        continue;
                    }
                    RemoteObject object = new RemoteObject();
                    object.setKey(summary.getKey());
                    object.setSize(summary.getSize());
                    object.setEtag(summary.getETag());
                    object.setLastModified(summary.getLastModified());
                    objects.add(object);
                }
                if (listing.isTruncated()) {
                    marker = StringUtils.trimToNull(listing.getNextMarker());
                    if (marker == null) {
                        marker = lastKey;
                    }
                } else {
                    marker = null;
                }
                if (!objects.isEmpty() || marker == null) {
                    SourceObjectPage page = new SourceObjectPage();
                    page.setObjects(objects);
                    page.setNextToken(marker);
                    return page;
                }
            }
        } catch (Exception exception) {
            throw new IllegalStateException("OSS 列举对象失败: " + exception.getMessage(), exception);
        } finally {
            client.shutdown();
        }
    }

    @Override
    public void download(MultimodalSourcePO source, String key, File target) {
        OSS client = client(source);
        try (OSSObject object = client.getObject(source.getBucket(), key)) {
            Files.copy(object.getObjectContent(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception exception) {
            throw new IllegalStateException("OSS 下载对象失败: " + exception.getMessage(), exception);
        } finally {
            client.shutdown();
        }
    }

    private OSS client(MultimodalSourcePO source) {
        return new OSSClientBuilder().build(source.getEndpoint(), source.getAccessKey(),
                PasswordUtils.decodePassword(source.getSecretKey()));
    }
}
